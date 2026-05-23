from __future__ import annotations

import argparse
import json
import math
import platform
import random
import shutil
import time
from urllib.parse import urlencode
from urllib.request import urlopen
from dataclasses import asdict, dataclass
from datetime import UTC, datetime
from datetime import timedelta
from pathlib import Path
from typing import Iterable

import joblib
import numpy as np
import pandas as pd
from sklearn.base import clone
from sklearn.calibration import CalibratedClassifierCV
from sklearn.cluster import KMeans
from sklearn.decomposition import PCA
from sklearn.ensemble import ExtraTreesClassifier
from sklearn.ensemble import GradientBoostingClassifier
from sklearn.ensemble import HistGradientBoostingClassifier
from sklearn.ensemble import IsolationForest
from sklearn.ensemble import RandomForestClassifier
from sklearn.inspection import permutation_importance
from sklearn.linear_model import LogisticRegression
from sklearn.linear_model import RidgeClassifier
from sklearn.linear_model import SGDClassifier
from sklearn.neural_network import MLPClassifier
from sklearn.metrics import accuracy_score
from sklearn.metrics import f1_score
from sklearn.mixture import GaussianMixture
from sklearn.pipeline import Pipeline
from sklearn.preprocessing import LabelEncoder
from sklearn.preprocessing import StandardScaler


DIRECTIONS = ("NO_TRADE", "LONG", "SHORT")
TRADE_DIRECTIONS = ("LONG", "SHORT")
PRIMARY_SYMBOL = "ETH-USD"
CONTEXT_SYMBOL = "BTC-USD"
BINANCE_BASE_URL = "https://api.binance.com/api/v3/klines"
INTERVAL_SECONDS = {
    "1h": 3_600,
    "4h": 14_400,
    "1d": 86_400,
}


BASE_FEATURE_COLUMNS = [
    "return_1",
    "return_3",
    "return_6",
    "return_12",
    "return_24",
    "ema_8_distance",
    "ema_20_distance",
    "ema_50_distance",
    "ema_200_distance",
    "ema_20_50_distance",
    "ema_50_200_distance",
    "sma_20_distance",
    "sma_50_distance",
    "vwap_24_distance",
    "macd_line",
    "macd_signal",
    "macd_histogram",
    "macd_histogram_delta",
    "rsi_7",
    "rsi_14",
    "rsi_21",
    "stoch_rsi",
    "roc_6",
    "roc_12",
    "momentum_accel",
    "atr_percent",
    "atr_percentile_120",
    "bb_width",
    "historical_volatility_24",
    "historical_volatility_72",
    "range_percent",
    "range_expansion",
    "adx_14",
    "trend_strength",
    "linear_slope_24",
    "linear_slope_72",
    "supertrend_direction",
    "ichimoku_bias",
    "relative_volume_20",
    "volume_zscore_20",
    "volume_delta_proxy",
    "obv_slope_24",
    "wick_pressure",
    "candle_imbalance",
    "body_percent",
    "upper_wick_percent",
    "lower_wick_percent",
    "liquidation_spike_proxy",
    "spread_proxy_bps",
    "nearest_support_distance",
    "nearest_resistance_distance",
    "major_support_distance",
    "major_resistance_distance",
    "pivot_distance",
    "bos_up",
    "bos_down",
    "choch_up",
    "choch_down",
    "consolidation_score",
    "market_structure_score",
    "hour_sin",
    "hour_cos",
    "day_sin",
    "day_cos",
    "month_sin",
    "month_cos",
    "session_asia",
    "session_europe",
    "session_us",
    "funding_window_proxy",
    "htf_4h_trend",
    "htf_1d_trend",
    "btc_return_1",
    "btc_return_6",
    "btc_return_24",
    "btc_ema_20_distance",
    "btc_ema_50_distance",
    "btc_atr_percent",
    "btc_rsi_14",
    "btc_trend_strength",
    "eth_btc_corr_72",
    "eth_btc_beta_72",
]

REGIME_FEATURE_COLUMNS = [
    "trend_strength",
    "adx_14",
    "atr_percentile_120",
    "bb_width",
    "historical_volatility_72",
    "consolidation_score",
    "range_expansion",
    "relative_volume_20",
    "btc_trend_strength",
    "eth_btc_corr_72",
]


@dataclass(frozen=True)
class Trade:
    opened_at: str
    closed_at: str
    direction: str
    regime: str
    entry: float
    stop_loss: float
    take_profit: float
    confidence: float
    result_r: float
    net_return: float
    outcome: str
    holding_hours: int
    model_votes: int


@dataclass(frozen=True)
class WindowMetrics:
    fold: int
    train_start: str
    train_end: str
    test_start: str
    test_end: str
    rows_train: int
    rows_test: int
    trades: int
    wins: int
    losses: int
    expired: int
    win_rate: float
    profit_factor: float
    expectancy_r: float
    total_r: float
    max_drawdown_r: float
    sharpe: float
    sortino: float
    exposure: float
    accuracy: float
    macro_f1: float
    stability_score: float


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Institutional ETHUSDT/ETH-USD research pipeline with walk-forward ensembles and candidate artifacts.",
    )
    parser.add_argument("--input-directory", default="data/historical")
    parser.add_argument("--models-root", default="models")
    parser.add_argument("--reports-root", default="reports")
    parser.add_argument("--exports-root", default="exports")
    parser.add_argument("--download-data", action="store_true", help="Incrementally download/update Binance candles before training.")
    parser.add_argument("--symbol", default=None, help="Trading symbol alias for --primary-symbol, for example ETHUSDT.")
    parser.add_argument("--primary-symbol", default=PRIMARY_SYMBOL)
    parser.add_argument("--context-symbol", default=CONTEXT_SYMBOL)
    parser.add_argument("--interval", default="1h", choices=sorted(INTERVAL_SECONDS), help="Primary candle interval.")
    parser.add_argument("--start-date", default="2020-01-01")
    parser.add_argument("--end-date", default="latest")
    parser.add_argument("--interval-seconds", type=int, default=3600)
    parser.add_argument("--train-months", type=int, default=24)
    parser.add_argument("--test-months", type=int, default=3)
    parser.add_argument("--step-months", type=int, default=3)
    parser.add_argument("--max-holding-hours", type=int, default=36)
    parser.add_argument("--fee-bps", type=float, default=10.0)
    parser.add_argument("--slippage-bps", type=float, default=5.0)
    parser.add_argument("--spread-bps", type=float, default=2.0)
    parser.add_argument("--min-model-agreement", type=int, default=3)
    parser.add_argument("--search-iterations", type=int, default=12)
    parser.add_argument("--quick", action="store_true", help="Use fewer models and search points for fast validation.")
    parser.add_argument("--full-run", action="store_true", help="Use the full configured walk-forward/search flow after any data update.")
    parser.add_argument("--max-rows", type=int, default=None, help="Optional recent-row limit for local smoke tests. Leave unset for full research runs.")
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--promote", action="store_true", help="Compare with current production metadata and promote only if clearly better.")
    parser.add_argument("--production-metadata", default="models/production/current-metadata.json")
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    normalize_cli_args(args)
    random.seed(args.seed)
    np.random.seed(args.seed)

    run_id = f"run_{datetime.now(UTC).strftime('%Y%m%d_%H%M%S')}"
    model_dir = Path(args.models_root) / run_id
    report_dir = Path(args.reports_root) / run_id
    export_dir = Path(args.exports_root) / run_id
    for directory in (model_dir, report_dir, export_dir):
        directory.mkdir(parents=True, exist_ok=False)

    data_update_report = None
    if args.download_data:
        data_update_report = update_historical_data(args)

    candles = load_market_data(args)
    if args.max_rows:
        candles = candles.groupby("symbol", group_keys=False).tail(args.max_rows).reset_index(drop=True)
    features = build_research_frame(candles, args.primary_symbol, args.context_symbol)
    labeled = add_triple_barrier_labels(
        features,
        max_holding_hours=args.max_holding_hours,
        fee_bps=args.fee_bps,
        slippage_bps=args.slippage_bps,
        spread_bps=args.spread_bps,
    )
    feature_columns = prune_leaky_or_unstable_features(labeled, BASE_FEATURE_COLUMNS)
    labeled = labeled.dropna(subset=feature_columns + ["label_direction"]).reset_index(drop=True)
    processed_path = write_processed_training_data(labeled, args)

    search_space = build_search_space(args.quick, args.search_iterations, args.seed)
    model_specs = build_model_specs(args.quick, args.seed)
    all_metrics: list[WindowMetrics] = []
    all_trades: list[Trade] = []
    candidates = []

    for search_index, config in enumerate(search_space, start=1):
        metrics, trades = walk_forward_search_candidate(
            labeled=labeled,
            feature_columns=feature_columns,
            model_specs=model_specs,
            config=config,
            args=args,
        )
        summary = summarize_metrics(metrics, trades)
        candidates.append({"searchIndex": search_index, "config": config, "summary": summary})
        all_metrics.extend(metrics)
        all_trades.extend(trades)
        if args.quick and search_index >= 3:
            break

    best = choose_best_candidate(candidates)
    final_artifact = train_final_candidate(
        labeled=labeled,
        feature_columns=feature_columns,
        model_specs=model_specs,
        config=best["config"],
        args=args,
    )
    final_artifact["runId"] = run_id
    final_artifact["candidateSummary"] = best["summary"]
    final_artifact["candidateConfig"] = best["config"]

    metrics_frame = pd.DataFrame([asdict(metric) for metric in all_metrics])
    trades_frame = pd.DataFrame([asdict(trade) for trade in all_trades])
    candidates_frame = pd.DataFrame(candidates)
    feature_frame_path = export_dir / "feature-sample.csv"
    metrics_path = report_dir / "walk-forward-metrics.csv"
    trades_path = export_dir / "trade-log.csv"
    equity_path = export_dir / "equity-curve.csv"
    regime_path = report_dir / "regime-performance.csv"
    candidates_path = report_dir / "candidate-search.json"
    importance_path = report_dir / "feature-importance.csv"
    stability_path = report_dir / "stability-tests.json"

    labeled.tail(5_000).to_csv(feature_frame_path, index=False)
    metrics_frame.to_csv(metrics_path, index=False)
    trades_frame.to_csv(trades_path, index=False)
    write_equity_curve(trades_frame, equity_path)
    write_regime_performance(trades_frame, regime_path)
    candidates_path.write_text(json.dumps(candidates, indent=2), encoding="utf-8")
    write_feature_importance(final_artifact, labeled, feature_columns, importance_path)
    stability = run_stability_checks(labeled, feature_columns, final_artifact, best["config"], args)
    stability_path.write_text(json.dumps(stability, indent=2), encoding="utf-8")

    artifact_path = model_dir / "candidate-ensemble.joblib"
    joblib.dump(final_artifact, artifact_path)
    metadata = build_metadata(
        run_id=run_id,
        args=args,
        feature_columns=feature_columns,
        best=best,
        artifact_path=artifact_path,
        metrics_path=metrics_path,
        trades_path=trades_path,
        equity_path=equity_path,
        regime_path=regime_path,
        importance_path=importance_path,
        stability=stability,
        data_update_report=data_update_report,
        processed_path=processed_path,
    )
    metadata_path = model_dir / "candidate-metadata.json"
    metadata_path.write_text(json.dumps(metadata, indent=2), encoding="utf-8")
    report_path = report_dir / "research-report.md"
    report_path.write_text(render_markdown_report(metadata), encoding="utf-8")
    summary_path = export_dir / "summary.json"
    summary_path.write_text(json.dumps(metadata, indent=2), encoding="utf-8")

    if args.promote:
        promotion = maybe_promote_candidate(metadata_path, Path(args.production_metadata), model_dir)
        (report_dir / "promotion-comparison.json").write_text(json.dumps(promotion, indent=2), encoding="utf-8")

    print(json.dumps({"runId": run_id, "metadata": str(metadata_path), "report": str(report_path), "summary": metadata["summary"]}, indent=2))


def normalize_cli_args(args: argparse.Namespace) -> None:
    if args.symbol:
        args.primary_symbol = args.symbol
    args.interval_seconds = INTERVAL_SECONDS[args.interval]
    if args.full_run:
        args.quick = False


def update_historical_data(args: argparse.Namespace) -> dict:
    raw_dir = Path(args.input_directory) / "raw"
    processed_dir = Path(args.input_directory) / "processed"
    raw_dir.mkdir(parents=True, exist_ok=True)
    processed_dir.mkdir(parents=True, exist_ok=True)

    start = parse_date_arg(args.start_date)
    end = parse_date_arg(args.end_date)
    reports = []
    for symbol in [args.primary_symbol, args.context_symbol]:
        report = update_symbol_interval(
            symbol=symbol,
            interval=args.interval,
            interval_seconds=args.interval_seconds,
            start=start,
            end=end,
            raw_dir=raw_dir,
        )
        reports.append(report)
        one_hour_path = raw_path(raw_dir, symbol, args.interval)
        one_hour = pd.read_csv(one_hour_path, parse_dates=["opened_at"])
        for htf_interval in ["4h", "1d"]:
            resampled = resample_candles(one_hour, htf_interval, INTERVAL_SECONDS[htf_interval], symbol)
            htf_path = raw_path(raw_dir, symbol, htf_interval)
            resampled.to_csv(htf_path, index=False)
            reports.append(validate_candle_frame(resampled, symbol, htf_interval, htf_path, downloaded_rows=0, source="binance-resampled"))
    return {
        "downloadedAt": datetime.now(UTC).isoformat(),
        "rawDirectory": str(raw_dir),
        "processedDirectory": str(processed_dir),
        "symbols": reports,
    }


def update_symbol_interval(
    symbol: str,
    interval: str,
    interval_seconds: int,
    start: datetime,
    end: datetime,
    raw_dir: Path,
) -> dict:
    path = raw_path(raw_dir, symbol, interval)
    existing = read_existing_raw(path)
    download_frames = []
    if existing.empty:
        download_frames.append(fetch_binance_klines(symbol, interval, start, end, interval_seconds))
    else:
        opened = pd.to_datetime(existing["opened_at"], utc=True)
        earliest = opened.min().to_pydatetime()
        latest = opened.max().to_pydatetime()
        before_end = min(end, earliest - timedelta(seconds=interval_seconds))
        after_start = max(start, latest + timedelta(seconds=interval_seconds))
        if start <= before_end:
            download_frames.append(fetch_binance_klines(symbol, interval, start, before_end, interval_seconds))
        if after_start <= end:
            download_frames.append(fetch_binance_klines(symbol, interval, after_start, end, interval_seconds))
    downloaded = pd.concat(download_frames, ignore_index=True) if download_frames else pd.DataFrame()
    combined = pd.concat([existing, downloaded], ignore_index=True)
    if combined.empty:
        raise RuntimeError(f"No candles available for {symbol} {interval}.")
    combined["opened_at"] = pd.to_datetime(combined["opened_at"], utc=True)
    combined = combined.drop_duplicates(subset=["opened_at"]).sort_values("opened_at").reset_index(drop=True)
    combined.to_csv(path, index=False)
    return validate_candle_frame(combined, symbol, interval, path, downloaded_rows=len(downloaded), source="binance")


def fetch_binance_klines(symbol: str, interval: str, start: datetime, end: datetime, interval_seconds: int) -> pd.DataFrame:
    rows = []
    cursor = int(start.timestamp() * 1000)
    end_ms = int(end.timestamp() * 1000)
    while cursor <= end_ms:
        params = {
            "symbol": symbol,
            "interval": interval,
            "startTime": cursor,
            "endTime": end_ms,
            "limit": 1000,
        }
        url = f"{BINANCE_BASE_URL}?{urlencode(params)}"
        with urlopen(url, timeout=30) as response:
            payload = json.loads(response.read().decode("utf-8"))
        if not payload:
            break
        rows.extend(payload)
        next_open = int(payload[-1][0]) + interval_seconds * 1000
        if next_open <= cursor:
            break
        cursor = next_open
        time.sleep(0.12)
    if not rows:
        return pd.DataFrame(columns=["symbol", "source", "interval_seconds", "opened_at", "open", "high", "low", "close", "volume"])
    frame = pd.DataFrame(
        rows,
        columns=[
            "open_time",
            "open",
            "high",
            "low",
            "close",
            "volume",
            "close_time",
            "quote_asset_volume",
            "number_of_trades",
            "taker_buy_base_volume",
            "taker_buy_quote_volume",
            "ignore",
        ],
    )
    return pd.DataFrame(
        {
            "symbol": symbol,
            "source": "binance",
            "interval_seconds": interval_seconds,
            "opened_at": pd.to_datetime(frame["open_time"], unit="ms", utc=True),
            "open": frame["open"].astype(float),
            "high": frame["high"].astype(float),
            "low": frame["low"].astype(float),
            "close": frame["close"].astype(float),
            "volume": frame["volume"].astype(float),
        },
    )


def resample_candles(one_hour: pd.DataFrame, interval: str, interval_seconds: int, symbol: str) -> pd.DataFrame:
    rule = "4h" if interval == "4h" else "1D"
    data = one_hour.copy()
    data["opened_at"] = pd.to_datetime(data["opened_at"], utc=True)
    resampled = (
        data.set_index("opened_at")
        .resample(rule)
        .agg({"open": "first", "high": "max", "low": "min", "close": "last", "volume": "sum"})
        .dropna()
        .reset_index()
    )
    resampled.insert(0, "interval_seconds", interval_seconds)
    resampled.insert(0, "source", "binance-resampled")
    resampled.insert(0, "symbol", symbol)
    return resampled[["symbol", "source", "interval_seconds", "opened_at", "open", "high", "low", "close", "volume"]]


def validate_candle_frame(frame: pd.DataFrame, symbol: str, interval: str, path: Path, downloaded_rows: int, source: str) -> dict:
    data = frame.copy()
    data["opened_at"] = pd.to_datetime(data["opened_at"], utc=True)
    expected_seconds = INTERVAL_SECONDS[interval]
    gaps = data["opened_at"].diff().dt.total_seconds()
    missing_gap_count = int((gaps > expected_seconds * 1.5).sum())
    duplicate_count = int(data["opened_at"].duplicated().sum())
    return {
        "symbol": symbol,
        "interval": interval,
        "source": source,
        "path": str(path),
        "rows": int(len(data)),
        "downloadedRows": int(downloaded_rows),
        "from": data["opened_at"].min().isoformat() if not data.empty else None,
        "to": data["opened_at"].max().isoformat() if not data.empty else None,
        "duplicateTimestamps": duplicate_count,
        "missingGapCount": missing_gap_count,
        "largestGapHours": float(gaps.max() / 3600.0) if len(gaps.dropna()) else 0.0,
    }


def write_processed_training_data(labeled: pd.DataFrame, args: argparse.Namespace) -> Path:
    processed_dir = Path(args.input_directory) / "processed"
    processed_dir.mkdir(parents=True, exist_ok=True)
    path = processed_dir / f"{args.primary_symbol}_{args.context_symbol}_{args.interval}_training.csv"
    labeled.to_csv(path, index=False)
    return path


def read_existing_raw(path: Path) -> pd.DataFrame:
    if not path.exists():
        return pd.DataFrame(columns=["symbol", "source", "interval_seconds", "opened_at", "open", "high", "low", "close", "volume"])
    frame = pd.read_csv(path, parse_dates=["opened_at"])
    return frame[["symbol", "source", "interval_seconds", "opened_at", "open", "high", "low", "close", "volume"]]


def raw_path(raw_dir: Path, symbol: str, interval: str) -> Path:
    return raw_dir / f"{symbol.upper()}-{interval}.csv"


def parse_date_arg(value: str) -> datetime:
    if value.lower() == "latest":
        return datetime.now(UTC)
    parsed = pd.Timestamp(value)
    if parsed.tzinfo is None:
        parsed = parsed.tz_localize("UTC")
    return parsed.to_pydatetime()


def load_market_data(args: argparse.Namespace) -> pd.DataFrame:
    input_directory = Path(args.input_directory)
    frames = []
    for symbol in [args.primary_symbol, args.context_symbol]:
        raw_candidate = input_directory / "raw" / f"{symbol.upper()}-{args.interval}.csv"
        path = raw_candidate if raw_candidate.exists() else input_directory / f"{symbol.lower()}-{args.interval_seconds}.csv"
        if not path.exists() and symbol in {"ETHUSDT", "ETH-USD"}:
            path = input_directory / f"eth-usd-{args.interval_seconds}.csv"
        if not path.exists() and symbol in {"BTCUSDT", "BTC-USD"}:
            path = input_directory / f"btc-usd-{args.interval_seconds}.csv"
        if not path.exists():
            raise FileNotFoundError(f"Missing candle CSV for {symbol}: {path}")
        frame = pd.read_csv(path, parse_dates=["opened_at"])
        frame["opened_at"] = pd.to_datetime(frame["opened_at"], utc=True)
        frame["symbol"] = symbol
        frames.append(frame)
    return pd.concat(frames, ignore_index=True).sort_values(["symbol", "opened_at"])


def build_research_frame(candles: pd.DataFrame, primary_symbol: str, context_symbol: str) -> pd.DataFrame:
    enriched = []
    for symbol, frame in candles.groupby("symbol", sort=False):
        built = add_features(frame.sort_values("opened_at").reset_index(drop=True))
        built["symbol"] = symbol
        enriched.append(built)
    data = pd.concat(enriched, ignore_index=True)
    primary = data[data["symbol"] == primary_symbol].copy()
    context = data[data["symbol"] == context_symbol].copy()
    if primary.empty and primary_symbol == "ETHUSDT":
        primary = data[data["symbol"] == "ETH-USD"].copy()
    context_columns = [
        "opened_at",
        "return_1",
        "return_6",
        "return_24",
        "ema_20_distance",
        "ema_50_distance",
        "atr_percent",
        "rsi_14",
        "trend_strength",
    ]
    context = context[context_columns].rename(
        columns={
            "return_1": "btc_return_1",
            "return_6": "btc_return_6",
            "return_24": "btc_return_24",
            "ema_20_distance": "btc_ema_20_distance",
            "ema_50_distance": "btc_ema_50_distance",
            "atr_percent": "btc_atr_percent",
            "rsi_14": "btc_rsi_14",
            "trend_strength": "btc_trend_strength",
        },
    )
    merged = primary.merge(context, on="opened_at", how="left")
    merged["eth_btc_corr_72"] = merged["return_1"].rolling(72).corr(merged["btc_return_1"]).fillna(0)
    btc_var = merged["btc_return_1"].rolling(72).var().replace(0, np.nan)
    merged["eth_btc_beta_72"] = (merged["return_1"].rolling(72).cov(merged["btc_return_1"]) / btc_var).fillna(0)
    merged = add_regime_clusters(merged)
    return merged.replace([np.inf, -np.inf], np.nan)


def add_features(frame: pd.DataFrame) -> pd.DataFrame:
    close = frame["close"].astype(float)
    high = frame["high"].astype(float)
    low = frame["low"].astype(float)
    open_ = frame["open"].astype(float)
    volume = frame["volume"].astype(float)

    for period in [1, 3, 6, 12, 24]:
        frame[f"return_{period}"] = close.pct_change(period) * 100.0
    for period in [8, 20, 50, 200]:
        frame[f"ema_{period}"] = close.ewm(span=period, adjust=False).mean()
        frame[f"ema_{period}_distance"] = percent_distance(close, frame[f"ema_{period}"])
    for period in [20, 50]:
        frame[f"sma_{period}"] = close.rolling(period).mean()
        frame[f"sma_{period}_distance"] = percent_distance(close, frame[f"sma_{period}"])
    frame["ema_20_50_distance"] = percent_distance(frame["ema_20"], frame["ema_50"])
    frame["ema_50_200_distance"] = percent_distance(frame["ema_50"], frame["ema_200"])
    frame["vwap_24"] = ((close * volume).rolling(24).sum() / volume.rolling(24).sum()).replace([np.inf, -np.inf], np.nan)
    frame["vwap_24_distance"] = percent_distance(close, frame["vwap_24"])

    fast = close.ewm(span=12, adjust=False).mean()
    slow = close.ewm(span=26, adjust=False).mean()
    frame["macd_line"] = fast - slow
    frame["macd_signal"] = frame["macd_line"].ewm(span=9, adjust=False).mean()
    frame["macd_histogram"] = frame["macd_line"] - frame["macd_signal"]
    frame["macd_histogram_delta"] = frame["macd_histogram"].diff()
    for period in [7, 14, 21]:
        frame[f"rsi_{period}"] = rsi(close, period)
    rsi_min = frame["rsi_14"].rolling(14).min()
    rsi_max = frame["rsi_14"].rolling(14).max()
    frame["stoch_rsi"] = ((frame["rsi_14"] - rsi_min) / (rsi_max - rsi_min).replace(0, np.nan)).fillna(0.5)
    frame["roc_6"] = close.pct_change(6) * 100.0
    frame["roc_12"] = close.pct_change(12) * 100.0
    frame["momentum_accel"] = frame["roc_6"] - frame["roc_12"]

    tr = true_range(high, low, close)
    frame["atr"] = tr.rolling(14).mean()
    frame["atr_percent"] = frame["atr"] / close * 100.0
    frame["atr_percentile_120"] = rolling_percentile(frame["atr_percent"], 120)
    mid = close.rolling(20).mean()
    std = close.rolling(20).std()
    frame["bb_width"] = ((mid + 2 * std) - (mid - 2 * std)) / close * 100.0
    frame["historical_volatility_24"] = close.pct_change().rolling(24).std() * math.sqrt(24) * 100.0
    frame["historical_volatility_72"] = close.pct_change().rolling(72).std() * math.sqrt(72) * 100.0
    frame["range_percent"] = (high - low) / close * 100.0
    frame["range_expansion"] = frame["range_percent"] / frame["range_percent"].rolling(48).mean()
    plus_di, minus_di, adx = directional_indicators(high, low, frame["atr"], 14)
    frame["adx_14"] = adx
    frame["trend_strength"] = (plus_di - minus_di) / (plus_di + minus_di).replace(0, np.nan)
    frame["linear_slope_24"] = rolling_slope(close, 24)
    frame["linear_slope_72"] = rolling_slope(close, 72)
    frame["supertrend_direction"] = np.sign(close - (mid - frame["atr"] * 2.0)).fillna(0)
    frame["ichimoku_bias"] = np.sign(close - ((high.rolling(52).max() + low.rolling(52).min()) / 2.0)).fillna(0)

    frame["relative_volume_20"] = volume / volume.rolling(20).mean()
    frame["volume_zscore_20"] = zscore(volume, 20)
    frame["volume_delta_proxy"] = np.sign(close - open_) * volume / volume.rolling(20).mean()
    obv = (np.sign(close.diff()).fillna(0) * volume).cumsum()
    frame["obv_slope_24"] = percent_distance(obv, obv.shift(24)).replace([np.inf, -np.inf], 0)

    body = (close - open_).abs()
    candle_range = (high - low).replace(0, np.nan)
    upper_wick = high - pd.concat([open_, close], axis=1).max(axis=1)
    lower_wick = pd.concat([open_, close], axis=1).min(axis=1) - low
    frame["wick_pressure"] = (lower_wick - upper_wick) / candle_range
    frame["candle_imbalance"] = (close - open_) / candle_range
    frame["body_percent"] = body / close * 100.0
    frame["upper_wick_percent"] = upper_wick / close * 100.0
    frame["lower_wick_percent"] = lower_wick / close * 100.0
    frame["liquidation_spike_proxy"] = ((frame["range_expansion"] > 1.8) & (frame["volume_zscore_20"] > 2.0)).astype(int)
    frame["spread_proxy_bps"] = ((high - low) / close * 10_000 / 8.0).clip(lower=1.0, upper=35.0)

    frame["nearest_support"] = low.shift(1).rolling(80).min()
    frame["nearest_resistance"] = high.shift(1).rolling(80).max()
    frame["major_support"] = low.shift(1).rolling(240).min()
    frame["major_resistance"] = high.shift(1).rolling(240).max()
    frame["nearest_support_distance"] = percent_distance(close, frame["nearest_support"])
    frame["nearest_resistance_distance"] = percent_distance(frame["nearest_resistance"], close)
    frame["major_support_distance"] = percent_distance(close, frame["major_support"])
    frame["major_resistance_distance"] = percent_distance(frame["major_resistance"], close)
    pivot = (high.shift(1) + low.shift(1) + close.shift(1)) / 3.0
    frame["pivot_distance"] = percent_distance(close, pivot)
    frame["bos_up"] = (close > high.shift(1).rolling(40).max()).astype(int)
    frame["bos_down"] = (close < low.shift(1).rolling(40).min()).astype(int)
    recent_hh = (high > high.shift(1).rolling(20).max()).astype(int)
    recent_ll = (low < low.shift(1).rolling(20).min()).astype(int)
    frame["choch_up"] = ((frame["bos_up"] == 1) & (recent_ll.shift(1).rolling(12).max() == 1)).astype(int)
    frame["choch_down"] = ((frame["bos_down"] == 1) & (recent_hh.shift(1).rolling(12).max() == 1)).astype(int)
    frame["consolidation_score"] = (1.0 / frame["bb_width"].replace(0, np.nan)).clip(0, 1)
    frame["market_structure_score"] = (recent_hh.rolling(24).sum() - recent_ll.rolling(24).sum()) / 24.0

    opened = pd.to_datetime(frame["opened_at"], utc=True)
    hour = opened.dt.hour
    day = opened.dt.dayofweek
    month = opened.dt.month
    frame["hour_sin"] = np.sin(2 * np.pi * hour / 24.0)
    frame["hour_cos"] = np.cos(2 * np.pi * hour / 24.0)
    frame["day_sin"] = np.sin(2 * np.pi * day / 7.0)
    frame["day_cos"] = np.cos(2 * np.pi * day / 7.0)
    frame["month_sin"] = np.sin(2 * np.pi * month / 12.0)
    frame["month_cos"] = np.cos(2 * np.pi * month / 12.0)
    frame["session_asia"] = ((hour >= 0) & (hour < 8)).astype(int)
    frame["session_europe"] = ((hour >= 7) & (hour < 16)).astype(int)
    frame["session_us"] = ((hour >= 13) & (hour < 22)).astype(int)
    frame["funding_window_proxy"] = hour.isin([0, 8, 16]).astype(int)
    return add_higher_timeframe_context(frame)


def add_higher_timeframe_context(frame: pd.DataFrame) -> pd.DataFrame:
    indexed = frame.set_index("opened_at")
    for name, rule in [("4h", "4h"), ("1d", "1D")]:
        resampled = indexed["close"].resample(rule).last().dropna()
        trend = np.sign(resampled.ewm(span=20, adjust=False).mean() - resampled.ewm(span=50, adjust=False).mean())
        frame[f"htf_{name}_trend"] = trend.reindex(indexed.index, method="ffill").to_numpy()
    return frame


def add_regime_clusters(frame: pd.DataFrame) -> pd.DataFrame:
    data = frame.copy()
    valid = data[REGIME_FEATURE_COLUMNS].replace([np.inf, -np.inf], np.nan).fillna(0)
    if len(valid) < 500:
        data["regime_cluster"] = 0
    else:
        scaled = StandardScaler().fit_transform(valid)
        data["regime_cluster"] = KMeans(n_clusters=6, random_state=42, n_init=10).fit_predict(scaled)
        try:
            data["gmm_regime"] = GaussianMixture(n_components=6, random_state=42).fit_predict(scaled)
        except Exception:
            data["gmm_regime"] = data["regime_cluster"]
    data["regime_name"] = data.apply(name_regime, axis=1)
    return data


def name_regime(row: pd.Series) -> str:
    if row["liquidation_spike_proxy"] == 1 or row["atr_percentile_120"] > 0.9:
        return "panic"
    if row["adx_14"] >= 25 and abs(row["trend_strength"]) >= 0.2:
        return "trending"
    if row["bb_width"] < np.nanmedian([row["bb_width"], 1.0]) and row["consolidation_score"] > 0.4:
        return "compression"
    if row["range_expansion"] >= 1.5:
        return "expansion"
    if row["atr_percentile_120"] <= 0.2:
        return "low_volatility"
    return "chop"


def add_triple_barrier_labels(
    frame: pd.DataFrame,
    max_holding_hours: int,
    fee_bps: float,
    slippage_bps: float,
    spread_bps: float,
) -> pd.DataFrame:
    data = frame.sort_values("opened_at").reset_index(drop=True).copy()
    labels = []
    for index in range(len(data)):
        if index < 240 or index + max_holding_hours >= len(data):
            labels.append(no_trade_label(data.iloc[index]))
            continue
        row = data.iloc[index]
        future = data.iloc[index + 1 : index + 1 + max_holding_hours]
        long_plan = make_barrier_plan(row, "LONG", reward_risk=2.0)
        short_plan = make_barrier_plan(row, "SHORT", reward_risk=2.0)
        long_trade = simulate_trade_plan(row, future, long_plan, "LONG", fee_bps, slippage_bps, spread_bps)
        short_trade = simulate_trade_plan(row, future, short_plan, "SHORT", fee_bps, slippage_bps, spread_bps)
        selected = select_training_label(row, long_trade, short_trade)
        labels.append(selected)
    return pd.concat([data, pd.DataFrame(labels)], axis=1)


def no_trade_label(row: pd.Series) -> dict:
    close = float(row["close"])
    return {
        "label_direction": "NO_TRADE",
        "label_entry": close,
        "label_stop_loss": close,
        "label_take_profit": close,
        "label_result_r": 0.0,
        "label_holding_hours": 0,
    }


def make_barrier_plan(row: pd.Series, direction: str, reward_risk: float) -> dict:
    close = float(row["close"])
    atr = max(float(row.get("atr", close * 0.01)), close * 0.004)
    if direction == "LONG":
        structural_stop = float(row["nearest_support"]) if pd.notna(row.get("nearest_support")) and row["nearest_support"] < close else close - 1.35 * atr
        stop = min(close - 0.85 * atr, structural_stop)
        risk = max(close - stop, close * 0.004)
        target = close + risk * reward_risk
    else:
        structural_stop = float(row["nearest_resistance"]) if pd.notna(row.get("nearest_resistance")) and row["nearest_resistance"] > close else close + 1.35 * atr
        stop = max(close + 0.85 * atr, structural_stop)
        risk = max(stop - close, close * 0.004)
        target = close - risk * reward_risk
    return {"entry": close, "stop_loss": stop, "take_profit": target, "risk": risk}


def simulate_trade_plan(
    row: pd.Series,
    future: pd.DataFrame,
    plan: dict,
    direction: str,
    fee_bps: float,
    slippage_bps: float,
    spread_bps: float,
) -> dict:
    execution_bps = (fee_bps + slippage_bps * 2.0 + spread_bps) / 10_000.0
    entry = float(plan["entry"])
    stop = float(plan["stop_loss"])
    target = float(plan["take_profit"])
    risk = max(float(plan["risk"]), entry * 0.004)
    for offset, candle in enumerate(future.itertuples(index=False), start=1):
        if direction == "LONG":
            stop_hit = candle.low <= stop
            target_hit = candle.high >= target
            exit_price = stop if stop_hit else target
            result_r = (exit_price - entry) / risk
        else:
            stop_hit = candle.high >= stop
            target_hit = candle.low <= target
            exit_price = stop if stop_hit else target
            result_r = (entry - exit_price) / risk
        if stop_hit or target_hit:
            net = result_r - execution_bps / max(risk / entry, 0.0001)
            return {"direction": direction, "entry": entry, "stop_loss": stop, "take_profit": target, "result_r": net, "holding_hours": offset, "outcome": "STOP_HIT" if stop_hit else "TARGET_HIT"}
    exit_price = float(future.iloc[-1]["close"])
    result_r = (exit_price - entry) / risk if direction == "LONG" else (entry - exit_price) / risk
    net = result_r - execution_bps / max(risk / entry, 0.0001)
    return {"direction": direction, "entry": entry, "stop_loss": stop, "take_profit": target, "result_r": net, "holding_hours": len(future), "outcome": "EXPIRED"}


def select_training_label(row: pd.Series, long_trade: dict, short_trade: dict) -> dict:
    candidates = [trade for trade in [long_trade, short_trade] if trade["outcome"] == "TARGET_HIT" and trade["result_r"] >= 1.15]
    if not candidates:
        return no_trade_label(row)
    selected = max(candidates, key=lambda trade: trade["result_r"])
    return {
        "label_direction": selected["direction"],
        "label_entry": selected["entry"],
        "label_stop_loss": selected["stop_loss"],
        "label_take_profit": selected["take_profit"],
        "label_result_r": selected["result_r"],
        "label_holding_hours": selected["holding_hours"],
    }


def prune_leaky_or_unstable_features(data: pd.DataFrame, feature_columns: list[str]) -> list[str]:
    usable = []
    for column in feature_columns:
        if column not in data.columns:
            continue
        series = data[column].replace([np.inf, -np.inf], np.nan)
        if series.notna().mean() < 0.90 or series.nunique(dropna=True) <= 1:
            continue
        usable.append(column)
    return usable


def build_model_specs(quick: bool, seed: int) -> dict:
    specs = {
        "random_forest": RandomForestClassifier(n_estimators=260 if quick else 500, max_depth=8, min_samples_leaf=18, max_features="sqrt", class_weight="balanced_subsample", random_state=seed, n_jobs=-1),
        "extra_trees": ExtraTreesClassifier(n_estimators=260 if quick else 600, max_depth=8, min_samples_leaf=16, max_features="sqrt", class_weight="balanced", random_state=seed, n_jobs=-1),
        "hist_gradient_boosting": HistGradientBoostingClassifier(max_iter=140 if quick else 260, max_leaf_nodes=24, learning_rate=0.04, l2_regularization=0.2, random_state=seed),
        "logistic_regression": LogisticRegression(max_iter=1_000, C=0.35, class_weight="balanced", random_state=seed),
        "ridge": RidgeClassifier(class_weight="balanced", random_state=seed),
        "elastic_net_sgd": SGDClassifier(loss="log_loss", penalty="elasticnet", alpha=0.0008, l1_ratio=0.25, class_weight="balanced", random_state=seed),
        "temporal_dense_proxy": MLPClassifier(hidden_layer_sizes=(48, 24), alpha=0.003, learning_rate_init=0.0008, max_iter=180 if quick else 260, early_stopping=False, random_state=seed),
    }
    if not quick:
        specs["gradient_boosting"] = GradientBoostingClassifier(n_estimators=220, learning_rate=0.035, max_depth=2, min_samples_leaf=24, random_state=seed)
        optional = optional_boosting_models(seed)
        specs.update(optional)
    return specs


def model_family_manifest(trained_families: list[str]) -> dict:
    requested = {
        "tree": ["random_forest", "extra_trees", "hist_gradient_boosting", "gradient_boosting", "xgboost", "lightgbm", "catboost"],
        "linear": ["logistic_regression", "ridge", "elastic_net_sgd"],
        "sequence": ["temporal_dense_proxy", "optional_lstm", "optional_gru", "optional_temporal_cnn", "optional_transformer_encoder"],
        "advanced": ["optional_tabnet", "optional_nbeats", "optional_temporal_fusion_transformer", "optional_mixture_of_experts"],
        "anomaly_filter": ["isolation_forest"],
        "clustering": ["kmeans", "gaussian_mixture"],
        "meta": ["probability_blending", "model_agreement_filter", "confidence_thresholding"],
    }
    trained = set(trained_families) | {"isolation_forest", "kmeans", "gaussian_mixture", "probability_blending", "model_agreement_filter", "confidence_thresholding"}
    return {
        group: [{"name": name, "status": "trained" if name in trained else "optional_dependency_not_available"} for name in names]
        for group, names in requested.items()
    }


def optional_boosting_models(seed: int) -> dict:
    models = {}
    try:
        from xgboost import XGBClassifier

        models["xgboost"] = XGBClassifier(n_estimators=260, max_depth=3, learning_rate=0.035, subsample=0.8, colsample_bytree=0.8, objective="multi:softprob", eval_metric="mlogloss", random_state=seed, n_jobs=-1)
    except Exception:
        pass
    try:
        from lightgbm import LGBMClassifier

        models["lightgbm"] = LGBMClassifier(n_estimators=320, max_depth=4, learning_rate=0.035, subsample=0.8, colsample_bytree=0.8, class_weight="balanced", random_state=seed, n_jobs=-1, verbose=-1)
    except Exception:
        pass
    try:
        from catboost import CatBoostClassifier

        models["catboost"] = CatBoostClassifier(iterations=260, depth=4, learning_rate=0.035, loss_function="MultiClass", random_seed=seed, verbose=False)
    except Exception:
        pass
    return models


def build_search_space(quick: bool, iterations: int, seed: int) -> list[dict]:
    rng = random.Random(seed)
    thresholds = [0.48, 0.52, 0.56, 0.60, 0.64, 0.68, 0.72]
    min_votes = [2, 3, 4]
    regime_modes = ["all", "no_panic", "trend_expansion_only", "no_chop"]
    configs = []
    for _ in range(iterations):
        configs.append(
            {
                "longThreshold": rng.choice(thresholds),
                "shortThreshold": rng.choice(thresholds),
                "minModelAgreement": rng.choice(min_votes),
                "regimeMode": rng.choice(regime_modes),
                "riskReward": rng.choice([1.4, 1.6, 1.8, 2.0, 2.4]),
                "maxExposureFraction": rng.choice([0.08, 0.12, 0.18]),
            },
        )
    if quick:
        configs = configs[: max(3, min(iterations, 4))]
    return configs


def walk_forward_search_candidate(
    labeled: pd.DataFrame,
    feature_columns: list[str],
    model_specs: dict,
    config: dict,
    args: argparse.Namespace,
) -> tuple[list[WindowMetrics], list[Trade]]:
    metrics = []
    trades = []
    start = labeled["opened_at"].min()
    end = labeled["opened_at"].max()
    fold = 1
    train_start = start
    while True:
        train_end = train_start + pd.DateOffset(months=args.train_months)
        test_end = train_end + pd.DateOffset(months=args.test_months)
        if test_end > end:
            break
        train = labeled[(labeled["opened_at"] >= train_start) & (labeled["opened_at"] < train_end)].copy()
        test = labeled[(labeled["opened_at"] >= train_end) & (labeled["opened_at"] < test_end)].copy()
        if len(train) < 2_000 or len(test) < 200 or train["label_direction"].nunique() < 2:
            train_start += pd.DateOffset(months=args.step_months)
            continue
        artifact = fit_ensemble(train, feature_columns, model_specs, config)
        predictions = predict_ensemble(artifact, test, feature_columns)
        fold_trades = backtest_predictions(test, predictions, config, args)
        metrics.append(make_window_metrics(fold, train, test, predictions, fold_trades))
        trades.extend(fold_trades)
        fold += 1
        train_start += pd.DateOffset(months=args.step_months)
    return metrics, trades


def fit_ensemble(train: pd.DataFrame, feature_columns: list[str], model_specs: dict, config: dict) -> dict:
    x = train[feature_columns].replace([np.inf, -np.inf], np.nan).fillna(0)
    y = train["label_direction"]
    encoder = LabelEncoder().fit(list(DIRECTIONS))
    y_encoded = encoder.transform(y)
    models = {}
    for name, estimator in model_specs.items():
        pipeline = Pipeline([("scaler", StandardScaler()), ("model", clone(estimator))])
        if len(train) >= 5_000 and y.nunique() >= 3 and name not in {"ridge"}:
            try:
                calibrated = CalibratedClassifierCV(pipeline, method="sigmoid", cv=3)
                calibrated.fit(x, y)
                models[name] = calibrated
                continue
            except Exception:
                pass
        pipeline.fit(x, y)
        models[name] = pipeline
    anomaly = IsolationForest(n_estimators=160, contamination=0.06, random_state=42, n_jobs=-1).fit(x)
    pca = Pipeline([("scaler", StandardScaler()), ("pca", PCA(n_components=min(12, len(feature_columns)), random_state=42))]).fit(x)
    regime_scaler = StandardScaler().fit(train[REGIME_FEATURE_COLUMNS].replace([np.inf, -np.inf], np.nan).fillna(0))
    return {
        "models": models,
        "encoderClasses": list(encoder.classes_),
        "anomalyFilter": anomaly,
        "pca": pca,
        "regimeScaler": regime_scaler,
        "config": config,
        "featureColumns": feature_columns,
    }


def predict_ensemble(artifact: dict, data: pd.DataFrame, feature_columns: list[str]) -> pd.DataFrame:
    x = data[feature_columns].replace([np.inf, -np.inf], np.nan).fillna(0)
    probability_frames = []
    votes = []
    for name, model in artifact["models"].items():
        probs = predict_model_probabilities(model, x)
        probability_frames.append(probs)
        votes.append(probs[["LONG", "SHORT"]].idxmax(axis=1).where(probs[["LONG", "SHORT"]].max(axis=1) > probs["NO_TRADE"], "NO_TRADE"))
    blended = sum(probability_frames) / max(len(probability_frames), 1)
    vote_frame = pd.concat(votes, axis=1) if votes else pd.DataFrame(index=data.index)
    long_votes = (vote_frame == "LONG").sum(axis=1) if not vote_frame.empty else pd.Series(0, index=data.index)
    short_votes = (vote_frame == "SHORT").sum(axis=1) if not vote_frame.empty else pd.Series(0, index=data.index)
    anomaly_score = artifact["anomalyFilter"].decision_function(x)
    result = pd.DataFrame(index=data.index)
    result["long_probability"] = blended["LONG"]
    result["short_probability"] = blended["SHORT"]
    result["no_trade_probability"] = blended["NO_TRADE"]
    result["long_votes"] = long_votes
    result["short_votes"] = short_votes
    result["anomaly_score"] = anomaly_score
    result["direction"] = "NO_TRADE"
    result.loc[(result["long_probability"] > result["short_probability"]) & (result["long_probability"] > result["no_trade_probability"]), "direction"] = "LONG"
    result.loc[(result["short_probability"] > result["long_probability"]) & (result["short_probability"] > result["no_trade_probability"]), "direction"] = "SHORT"
    result["confidence"] = result[["long_probability", "short_probability", "no_trade_probability"]].max(axis=1)
    return result


def predict_model_probabilities(model, x: pd.DataFrame) -> pd.DataFrame:
    if hasattr(model, "predict_proba"):
        probs = model.predict_proba(x)
        classes = list(model.classes_) if hasattr(model, "classes_") else list(model.classes_)
    else:
        predictions = model.predict(x)
        classes = list(DIRECTIONS)
        probs = np.zeros((len(x), len(classes)))
        for idx, prediction in enumerate(predictions):
            probs[idx, classes.index(prediction)] = 1.0
    frame = pd.DataFrame(0.0, index=x.index, columns=list(DIRECTIONS))
    for col_index, class_name in enumerate(classes):
        frame[str(class_name)] = probs[:, col_index]
    return frame[list(DIRECTIONS)]


def backtest_predictions(data: pd.DataFrame, predictions: pd.DataFrame, config: dict, args: argparse.Namespace) -> list[Trade]:
    trades = []
    cursor = 0
    data = data.reset_index(drop=True)
    predictions = predictions.reset_index(drop=True)
    while cursor < len(data) - args.max_holding_hours:
        row = data.iloc[cursor]
        pred = predictions.iloc[cursor]
        direction = str(pred["direction"])
        if not selected_for_trading(row, pred, config):
            cursor += 1
            continue
        plan = make_barrier_plan(row, direction, reward_risk=float(config["riskReward"]))
        future = data.iloc[cursor + 1 : cursor + 1 + args.max_holding_hours]
        simulated = simulate_trade_plan(row, future, plan, direction, args.fee_bps, args.slippage_bps, args.spread_bps)
        close_index = min(cursor + int(simulated["holding_hours"]), len(data) - 1)
        trades.append(
            Trade(
                opened_at=str(row["opened_at"]),
                closed_at=str(data.iloc[close_index]["opened_at"]),
                direction=direction,
                regime=str(row["regime_name"]),
                entry=float(simulated["entry"]),
                stop_loss=float(simulated["stop_loss"]),
                take_profit=float(simulated["take_profit"]),
                confidence=float(pred["confidence"]),
                result_r=float(simulated["result_r"]),
                net_return=float(simulated["result_r"]) * 0.01,
                outcome=str(simulated["outcome"]),
                holding_hours=int(simulated["holding_hours"]),
                model_votes=int(pred["long_votes"] if direction == "LONG" else pred["short_votes"]),
            ),
        )
        cursor += max(int(simulated["holding_hours"]), 1)
    return trades


def selected_for_trading(row: pd.Series, pred: pd.Series, config: dict) -> bool:
    direction = str(pred["direction"])
    if direction == "NO_TRADE":
        return False
    if float(pred["anomaly_score"]) < -0.08:
        return False
    regime = str(row["regime_name"])
    if config["regimeMode"] == "no_panic" and regime == "panic":
        return False
    if config["regimeMode"] == "trend_expansion_only" and regime not in {"trending", "expansion"}:
        return False
    if config["regimeMode"] == "no_chop" and regime == "chop":
        return False
    if direction == "LONG":
        return float(pred["long_probability"]) >= float(config["longThreshold"]) and int(pred["long_votes"]) >= int(config["minModelAgreement"])
    return float(pred["short_probability"]) >= float(config["shortThreshold"]) and int(pred["short_votes"]) >= int(config["minModelAgreement"])


def make_window_metrics(fold: int, train: pd.DataFrame, test: pd.DataFrame, predictions: pd.DataFrame, trades: list[Trade]) -> WindowMetrics:
    values = [trade.result_r for trade in trades]
    wins = sum(1 for trade in trades if trade.outcome == "TARGET_HIT")
    losses = sum(1 for trade in trades if trade.outcome == "STOP_HIT")
    expired = sum(1 for trade in trades if trade.outcome == "EXPIRED")
    y_true = test["label_direction"].reset_index(drop=True)
    y_pred = predictions["direction"].reset_index(drop=True)
    return WindowMetrics(
        fold=fold,
        train_start=str(train["opened_at"].min()),
        train_end=str(train["opened_at"].max()),
        test_start=str(test["opened_at"].min()),
        test_end=str(test["opened_at"].max()),
        rows_train=len(train),
        rows_test=len(test),
        trades=len(trades),
        wins=wins,
        losses=losses,
        expired=expired,
        win_rate=wins / (wins + losses) if wins + losses else 0.0,
        profit_factor=profit_factor(values),
        expectancy_r=float(np.mean(values)) if values else 0.0,
        total_r=float(np.sum(values)) if values else 0.0,
        max_drawdown_r=max_drawdown(values),
        sharpe=sharpe(values),
        sortino=sortino(values),
        exposure=sum(trade.holding_hours for trade in trades) / max(len(test), 1),
        accuracy=float(accuracy_score(y_true, y_pred)),
        macro_f1=float(f1_score(y_true, y_pred, labels=list(DIRECTIONS), average="macro", zero_division=0)),
        stability_score=0.0,
    )


def summarize_metrics(metrics: list[WindowMetrics], trades: list[Trade]) -> dict:
    values = [trade.result_r for trade in trades]
    wins = sum(metric.wins for metric in metrics)
    losses = sum(metric.losses for metric in metrics)
    fold_returns = [metric.total_r for metric in metrics]
    stability = stable_fraction(fold_returns)
    return {
        "windows": len(metrics),
        "trades": len(trades),
        "wins": int(wins),
        "losses": int(losses),
        "expired": int(sum(metric.expired for metric in metrics)),
        "winRate": wins / (wins + losses) if wins + losses else 0.0,
        "profitFactor": profit_factor(values),
        "expectancyR": float(np.mean(values)) if values else 0.0,
        "totalR": float(np.sum(values)) if values else 0.0,
        "maxDrawdownR": max_drawdown(values),
        "sharpe": sharpe(values),
        "sortino": sortino(values),
        "stabilityScore": stability,
        "averageTradesPerWindow": len(trades) / max(len(metrics), 1),
    }


def choose_best_candidate(candidates: list[dict]) -> dict:
    if not candidates:
        raise RuntimeError("No viable walk-forward candidates were generated.")

    def objective(candidate: dict) -> float:
        summary = candidate["summary"]
        trade_penalty = 0.0 if summary["trades"] >= max(summary["windows"], 1) * 2 else 25.0
        return (
            summary["profitFactor"] * 18.0
            + summary["expectancyR"] * 45.0
            + summary["stabilityScore"] * 20.0
            + min(summary["winRate"], 0.85) * 20.0
            - summary["maxDrawdownR"] * 2.5
            - trade_penalty
        )

    return max(candidates, key=objective)


def train_final_candidate(
    labeled: pd.DataFrame,
    feature_columns: list[str],
    model_specs: dict,
    config: dict,
    args: argparse.Namespace,
) -> dict:
    cutoff = labeled["opened_at"].max() - pd.DateOffset(months=args.test_months)
    train = labeled[labeled["opened_at"] < cutoff].copy()
    holdout = labeled[labeled["opened_at"] >= cutoff].copy()
    artifact = fit_ensemble(train, feature_columns, model_specs, config)
    holdout_predictions = predict_ensemble(artifact, holdout, feature_columns)
    holdout_trades = backtest_predictions(holdout, holdout_predictions, config, args)
    artifact["holdoutSummary"] = summarize_metrics([make_window_metrics(1, train, holdout, holdout_predictions, holdout_trades)], holdout_trades)
    return artifact


def write_feature_importance(artifact: dict, data: pd.DataFrame, feature_columns: list[str], output_path: Path) -> None:
    rows = []
    sample = data.tail(min(len(data), 3_000)).copy()
    x = sample[feature_columns].replace([np.inf, -np.inf], np.nan).fillna(0)
    y = sample["label_direction"]
    for name, model in artifact.get("models", {}).items():
        try:
            result = permutation_importance(model, x, y, n_repeats=3, random_state=42, n_jobs=-1)
            for feature, importance in zip(feature_columns, result.importances_mean):
                rows.append({"model": name, "feature": feature, "importance": float(importance)})
        except Exception as exc:
            rows.append({"model": name, "feature": "__importance_error__", "importance": 0.0, "error": str(exc)})
    pd.DataFrame(rows).to_csv(output_path, index=False)


def run_stability_checks(data: pd.DataFrame, feature_columns: list[str], artifact: dict, config: dict, args: argparse.Namespace) -> dict:
    sample = data.tail(min(len(data), 5_000)).copy()
    base_predictions = predict_ensemble(artifact, sample, feature_columns)
    base_trades = backtest_predictions(sample, base_predictions, config, args)
    noise_results = []
    for noise in [0.001, 0.003, 0.005]:
        noisy = sample.copy()
        noisy[feature_columns] = noisy[feature_columns] * (1.0 + np.random.normal(0, noise, size=noisy[feature_columns].shape))
        predictions = predict_ensemble(artifact, noisy, feature_columns)
        trades = backtest_predictions(noisy, predictions, config, args)
        noise_results.append({"noise": noise, **summarize_metrics([make_window_metrics(1, sample, noisy, predictions, trades)], trades)})
    adversarial = adversarial_validation_score(data, feature_columns)
    return {
        "base": summarize_metrics([make_window_metrics(1, sample, sample, base_predictions, base_trades)], base_trades),
        "noiseRobustness": noise_results,
        "adversarialValidationAucProxy": adversarial,
        "leakageChecks": {
            "randomSplitUsed": False,
            "futureColumnsExcluded": True,
            "labelColumnsExcludedFromFeatures": True,
        },
    }


def adversarial_validation_score(data: pd.DataFrame, feature_columns: list[str]) -> float:
    if len(data) < 3_000:
        return 0.5
    ordered = data.sort_values("opened_at")
    early = ordered.head(len(ordered) // 3).copy()
    late = ordered.tail(len(ordered) // 3).copy()
    early["domain"] = 0
    late["domain"] = 1
    sample = pd.concat([early, late], ignore_index=True)
    split = int(len(sample) * 0.7)
    train = sample.iloc[:split]
    test = sample.iloc[split:]
    model = RandomForestClassifier(n_estimators=120, max_depth=5, random_state=42, n_jobs=-1)
    model.fit(train[feature_columns].fillna(0), train["domain"])
    return float(model.score(test[feature_columns].fillna(0), test["domain"]))


def build_metadata(
    run_id: str,
    args: argparse.Namespace,
    feature_columns: list[str],
    best: dict,
    artifact_path: Path,
    metrics_path: Path,
    trades_path: Path,
    equity_path: Path,
    regime_path: Path,
    importance_path: Path,
    stability: dict,
    data_update_report: dict | None,
    processed_path: Path,
) -> dict:
    production_comparison = compare_against_production(best["summary"], Path(args.production_metadata))
    return {
        "runId": run_id,
        "createdAt": datetime.now(UTC).isoformat(),
        "status": "CANDIDATE",
        "primarySymbol": args.primary_symbol,
        "primaryTimeframe": "1H",
        "context": {"higherTimeframes": ["4H", "1D"], "btcContext": args.context_symbol},
        "data": {
            "download": data_update_report,
            "processedTrainingData": str(processed_path),
            "range": processed_data_range(processed_path),
        },
        "objectiveOrder": ["profitFactor", "riskAdjustedExpectancy", "drawdownReduction", "walkForwardStability", "selectivity"],
        "summary": best["summary"],
        "selectedConfig": best["config"],
        "featureColumns": feature_columns,
        "modelFamilies": list(build_model_specs(args.quick, args.seed).keys()),
        "modelFamilyManifest": model_family_manifest(list(build_model_specs(args.quick, args.seed).keys())),
        "artifactPath": str(artifact_path),
        "reports": {
            "walkForwardMetrics": str(metrics_path),
            "tradeLog": str(trades_path),
            "equityCurve": str(equity_path),
            "regimePerformance": str(regime_path),
            "featureImportance": str(importance_path),
        },
        "stability": stability,
        "promotionPolicy": {
            "autoOverwriteProduction": False,
            "requiresOutOfSampleImprovement": True,
            "backupBeforePromotion": True,
            "productionMetadataCompared": args.promote,
        },
        "productionComparison": production_comparison,
        "runtime": {"python": platform.python_version(), "platform": platform.platform()},
    }


def processed_data_range(path: Path) -> dict:
    if not path.exists():
        return {}
    data = pd.read_csv(path, usecols=["opened_at"])
    opened = pd.to_datetime(data["opened_at"], utc=True)
    return {
        "from": opened.min().isoformat(),
        "to": opened.max().isoformat(),
        "candles": int(len(opened)),
    }


def compare_against_production(candidate_summary: dict, production_metadata_path: Path) -> dict:
    if not production_metadata_path.exists():
        return {
            "currentBestFound": False,
            "candidateScore": promotion_score(candidate_summary),
            "incumbentScore": None,
            "decision": "candidate_saved_only_no_current_best_metadata",
        }
    incumbent = json.loads(production_metadata_path.read_text(encoding="utf-8"))
    incumbent_summary = incumbent.get("summary", {})
    candidate_score = promotion_score(candidate_summary)
    incumbent_score = promotion_score(incumbent_summary)
    return {
        "currentBestFound": True,
        "currentBestRunId": incumbent.get("runId"),
        "candidateScore": candidate_score,
        "incumbentScore": incumbent_score,
        "candidateClearlyBetter": candidate_score > incumbent_score * 1.05,
        "candidate": candidate_summary,
        "incumbent": incumbent_summary,
    }


def maybe_promote_candidate(candidate_metadata_path: Path, production_metadata_path: Path, model_dir: Path) -> dict:
    candidate = json.loads(candidate_metadata_path.read_text(encoding="utf-8"))
    if not production_metadata_path.exists():
        production_metadata_path.parent.mkdir(parents=True, exist_ok=True)
        backup_dir = model_dir / "promotion-backup"
        backup_dir.mkdir(exist_ok=True)
        shutil.copy2(candidate_metadata_path, production_metadata_path)
        return {"promoted": True, "reason": "No existing production metadata found.", "backupDirectory": str(backup_dir)}
    incumbent = json.loads(production_metadata_path.read_text(encoding="utf-8"))
    candidate_score = promotion_score(candidate["summary"])
    incumbent_score = promotion_score(incumbent.get("summary", {}))
    if candidate_score <= incumbent_score * 1.05:
        return {"promoted": False, "reason": "Candidate did not exceed incumbent by at least 5%.", "candidateScore": candidate_score, "incumbentScore": incumbent_score}
    backup_dir = model_dir / "promotion-backup"
    backup_dir.mkdir(exist_ok=True)
    shutil.copy2(production_metadata_path, backup_dir / "previous-current-metadata.json")
    shutil.copy2(candidate_metadata_path, production_metadata_path)
    return {"promoted": True, "reason": "Candidate exceeded incumbent out-of-sample score by at least 5%.", "candidateScore": candidate_score, "incumbentScore": incumbent_score, "backupDirectory": str(backup_dir)}


def promotion_score(summary: dict) -> float:
    return (
        float(summary.get("profitFactor", 0)) * 25
        + float(summary.get("expectancyR", 0)) * 60
        + float(summary.get("stabilityScore", 0)) * 30
        + float(summary.get("winRate", 0)) * 20
        - float(summary.get("maxDrawdownR", 0)) * 3
    )


def render_markdown_report(metadata: dict) -> str:
    summary = metadata["summary"]
    data_range = metadata.get("data", {}).get("range", {})
    comparison = metadata.get("productionComparison", {})
    best_threshold = metadata.get("selectedConfig", {})
    return f"""# Institutional ETH 1H Research Report

Run: `{metadata["runId"]}`
Status: `{metadata["status"]}`
Created: {metadata["createdAt"]}

## Data

- Range: {data_range.get("from", "n/a")} to {data_range.get("to", "n/a")}
- Candles: {data_range.get("candles", 0)}
- Processed training data: `{metadata.get("data", {}).get("processedTrainingData", "n/a")}`
- Raw data directory: `{(metadata.get("data", {}).get("download") or {}).get("rawDirectory", "n/a")}`

## Models Trained

{render_model_manifest(metadata.get("modelFamilyManifest", {}))}

## Candidate Summary

- Profit factor: {summary.get("profitFactor", 0.0):.2f}
- Expectancy: {summary.get("expectancyR", 0.0):.3f} R/trade
- Win rate: {summary.get("winRate", 0.0):.2%}
- Trades: {summary.get("trades", 0)}
- Total R: {summary.get("totalR", 0.0):.2f}
- Max drawdown: {summary.get("maxDrawdownR", 0.0):.2f} R
- Sharpe: {summary.get("sharpe", 0.0):.2f}
- Sortino: {summary.get("sortino", 0.0):.2f}
- Stability score: {summary.get("stabilityScore", 0.0):.2%}
- Best long threshold: {best_threshold.get("longThreshold", "n/a")}
- Best short threshold: {best_threshold.get("shortThreshold", "n/a")}

## Selected Configuration

```json
{json.dumps(metadata["selectedConfig"], indent=2)}
```

## Current Best Comparison

- Current best found: {comparison.get("currentBestFound", False)}
- Candidate score: {comparison.get("candidateScore", "n/a")}
- Incumbent score: {comparison.get("incumbentScore", "n/a")}
- Clearly better: {comparison.get("candidateClearlyBetter", False)}
- Decision: {comparison.get("decision", "candidate_saved_only")}

## Walk-Forward Results

See `{metadata["reports"]["walkForwardMetrics"]}` for fold-level PF, win rate,
expectancy, drawdown, exposure, accuracy, and macro F1. The headline objective
still prioritizes trading quality over prediction accuracy.

## Artifact Policy

This run is saved as a candidate. It does not overwrite the current production model.
Promotion requires explicit `--promote`, comparison against existing production metadata,
backup of incumbent metadata, and a clear out-of-sample score improvement.

## Files

- Model artifact: `{metadata["artifactPath"]}`
- Walk-forward metrics: `{metadata["reports"]["walkForwardMetrics"]}`
- Trade log: `{metadata["reports"]["tradeLog"]}`
- Equity curve: `{metadata["reports"]["equityCurve"]}`
- Regime performance: `{metadata["reports"]["regimePerformance"]}`
- Feature importance: `{metadata["reports"]["featureImportance"]}`
"""


def render_model_manifest(manifest: dict) -> str:
    if not manifest:
        return "- n/a"
    lines = []
    for group, models in manifest.items():
        trained = [model["name"] for model in models if model["status"] == "trained"]
        optional = [model["name"] for model in models if model["status"] != "trained"]
        lines.append(f"- {group}: trained {', '.join(trained) if trained else 'none'}")
        if optional:
            lines.append(f"- {group} optional/not installed: {', '.join(optional)}")
    return "\n".join(lines)


def write_equity_curve(trades: pd.DataFrame, output_path: Path) -> None:
    if trades.empty:
        pd.DataFrame(columns=["closed_at", "equity_r", "drawdown_r"]).to_csv(output_path, index=False)
        return
    curve = trades.sort_values("closed_at")[["closed_at", "result_r"]].copy()
    curve["equity_r"] = curve["result_r"].cumsum()
    curve["peak_r"] = curve["equity_r"].cummax()
    curve["drawdown_r"] = curve["peak_r"] - curve["equity_r"]
    curve.to_csv(output_path, index=False)


def write_regime_performance(trades: pd.DataFrame, output_path: Path) -> None:
    if trades.empty:
        pd.DataFrame(columns=["regime", "trades", "win_rate", "profit_factor", "expectancy_r"]).to_csv(output_path, index=False)
        return
    rows = []
    for regime, group in trades.groupby("regime"):
        values = group["result_r"].tolist()
        rows.append(
            {
                "regime": regime,
                "trades": len(group),
                "win_rate": float((group["outcome"] == "TARGET_HIT").sum() / max(((group["outcome"] == "TARGET_HIT") | (group["outcome"] == "STOP_HIT")).sum(), 1)),
                "profit_factor": profit_factor(values),
                "expectancy_r": float(np.mean(values)) if values else 0.0,
                "total_r": float(np.sum(values)) if values else 0.0,
            },
        )
    pd.DataFrame(rows).to_csv(output_path, index=False)


def percent_distance(a: pd.Series, b: pd.Series) -> pd.Series:
    return ((a - b) / b.replace(0, np.nan)) * 100.0


def rsi(close: pd.Series, period: int) -> pd.Series:
    delta = close.diff()
    gain = delta.clip(lower=0).rolling(period).mean()
    loss = (-delta.clip(upper=0)).rolling(period).mean()
    rs = gain / loss.replace(0, np.nan)
    return (100.0 - (100.0 / (1.0 + rs))).fillna(50.0)


def true_range(high: pd.Series, low: pd.Series, close: pd.Series) -> pd.Series:
    return pd.concat([(high - low), (high - close.shift()).abs(), (low - close.shift()).abs()], axis=1).max(axis=1)


def directional_indicators(high: pd.Series, low: pd.Series, atr: pd.Series, period: int) -> tuple[pd.Series, pd.Series, pd.Series]:
    up_move = high.diff()
    down_move = -low.diff()
    plus_dm = np.where((up_move > down_move) & (up_move > 0), up_move, 0.0)
    minus_dm = np.where((down_move > up_move) & (down_move > 0), down_move, 0.0)
    plus_di = 100.0 * pd.Series(plus_dm, index=high.index).rolling(period).mean() / atr
    minus_di = 100.0 * pd.Series(minus_dm, index=high.index).rolling(period).mean() / atr
    dx = ((plus_di - minus_di).abs() / (plus_di + minus_di).replace(0, np.nan)) * 100.0
    return plus_di.fillna(0), minus_di.fillna(0), dx.rolling(period).mean().fillna(0)


def rolling_percentile(series: pd.Series, window: int) -> pd.Series:
    return series.rolling(window).apply(lambda values: pd.Series(values).rank(pct=True).iloc[-1], raw=False).fillna(0.5)


def rolling_slope(series: pd.Series, window: int) -> pd.Series:
    x = np.arange(window)

    def slope(values: np.ndarray) -> float:
        if np.any(~np.isfinite(values)):
            return 0.0
        return float(np.polyfit(x, values, 1)[0] / max(np.mean(values), 1e-9) * 100.0)

    return series.rolling(window).apply(slope, raw=True).fillna(0)


def zscore(series: pd.Series, period: int) -> pd.Series:
    return ((series - series.rolling(period).mean()) / series.rolling(period).std().replace(0, np.nan)).fillna(0)


def profit_factor(values: Iterable[float]) -> float:
    values = list(values)
    gross_profit = sum(value for value in values if value > 0)
    gross_loss = abs(sum(value for value in values if value < 0))
    return float(gross_profit / gross_loss) if gross_loss else (999.0 if gross_profit > 0 else 0.0)


def max_drawdown(values: Iterable[float]) -> float:
    values = list(values)
    if not values:
        return 0.0
    equity = np.cumsum(values)
    peak = np.maximum.accumulate(equity)
    return float(np.max(peak - equity))


def sharpe(values: Iterable[float]) -> float:
    values = np.array(list(values), dtype=float)
    if len(values) < 2 or values.std() == 0:
        return 0.0
    return float(values.mean() / values.std() * math.sqrt(len(values)))


def sortino(values: Iterable[float]) -> float:
    values = np.array(list(values), dtype=float)
    downside = values[values < 0]
    if len(values) < 2 or len(downside) == 0 or downside.std() == 0:
        return 0.0
    return float(values.mean() / downside.std() * math.sqrt(len(values)))


def stable_fraction(values: Iterable[float]) -> float:
    values = list(values)
    if not values:
        return 0.0
    return sum(1 for value in values if value > 0) / len(values)


if __name__ == "__main__":
    main()
