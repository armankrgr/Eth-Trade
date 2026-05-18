from __future__ import annotations

import argparse
import json
import math
import os
import platform
from dataclasses import asdict, dataclass
from datetime import UTC, datetime
from pathlib import Path
from typing import Iterable

import joblib
import numpy as np
import pandas as pd
from sklearn.calibration import CalibratedClassifierCV
from sklearn.ensemble import GradientBoostingClassifier
from sklearn.ensemble import RandomForestClassifier
from sklearn.inspection import permutation_importance
from sklearn.metrics import precision_recall_fscore_support
from sklearn.model_selection import ParameterGrid
from sklearn.pipeline import Pipeline
from sklearn.preprocessing import StandardScaler


ARTIFACT_ROOT = Path(r"E:\Project\heavy-hourly")
MIN_FREE_GB = 30.0
DIRECTIONS = ("LONG", "SHORT")
MODEL_FAMILIES = ("random-forest", "gradient-boosting")

FEATURE_COLUMNS = [
    "rsi_7",
    "rsi_14",
    "rsi_21",
    "rsi_delta",
    "macd_line",
    "macd_signal",
    "macd_histogram",
    "macd_histogram_delta",
    "stoch_rsi",
    "roc_6",
    "roc_12",
    "momentum_accel",
    "ema_20_distance",
    "ema_50_distance",
    "ema_200_distance",
    "ema_20_50_distance",
    "ema_50_200_distance",
    "htf_4h_ema_alignment",
    "htf_1d_ema_alignment",
    "adx_14",
    "trend_strength",
    "structure_score",
    "bos_up",
    "bos_down",
    "choch_up",
    "choch_down",
    "atr_percent",
    "atr_percentile_120",
    "bb_width",
    "realized_vol_24",
    "support_distance",
    "resistance_distance",
    "major_support_distance",
    "major_resistance_distance",
    "pivot_distance",
    "fib_zone",
    "relative_volume_20",
    "volume_spike",
    "obv_slope_24",
    "vwap_distance",
    "latest_green",
    "latest_red",
    "bullish_engulfing",
    "bearish_engulfing",
    "pin_bar_bull",
    "pin_bar_bear",
    "doji",
    "upper_wick_percent",
    "lower_wick_percent",
    "body_percent",
    "hour_sin",
    "hour_cos",
    "day_sin",
    "day_cos",
    "session_asia",
    "session_europe",
    "session_us",
    "funding_period",
    "stop_distance_percent",
    "reward_risk",
    "sr_quality",
    "long_score",
    "short_score",
    "score_gap",
    "regime_trending",
    "regime_sideways",
    "regime_high_volatility",
    "regime_low_volatility",
    "regime_crash",
]


@dataclass(frozen=True)
class TradeResult:
    symbol: str
    direction: str
    opened_at: str
    confidence: float
    outcome: str
    result_r: float
    holding_hours: int


@dataclass(frozen=True)
class WindowResult:
    iteration: int
    symbol: str
    direction: str
    model_family: str
    threshold: float
    reward_risk: float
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
    average_confidence: float


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Train selective hourly BTC/ETH models optimized for trading quality.")
    parser.add_argument("--input-directory", default=r"E:\Project\Eth-Trade\data\historical")
    parser.add_argument("--artifact-root", default=str(ARTIFACT_ROOT))
    parser.add_argument("--symbols", nargs="+", default=["BTC-USD", "ETH-USD"])
    parser.add_argument("--train-months", type=int, default=24)
    parser.add_argument("--test-months", type=int, default=1)
    parser.add_argument("--step-months", type=int, default=1)
    parser.add_argument("--max-holding-hours", type=int, default=24)
    parser.add_argument("--fee-bps", type=float, default=10.0)
    parser.add_argument("--slippage-bps", type=float, default=5.0)
    parser.add_argument("--quick", action="store_true", help="Use a compact parameter grid for local iteration.")
    parser.add_argument("--version", default=None)
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    root = require_artifact_root(Path(args.artifact_root))
    configure_storage(root)
    version = args.version or f"selective-hourly-{datetime.now(UTC).strftime('%Y%m%d%H%M%S')}"

    candles = load_candles(Path(args.input_directory), args.symbols)
    features = build_features(candles)
    candidates = build_candidates(
        features,
        reward_risks=[0.5, 0.65, 0.8, 1.0],
        max_holding_hours=args.max_holding_hours,
        fee_bps=args.fee_bps,
        slippage_bps=args.slippage_bps,
    )
    candidates_path = root / "data" / f"{version}-candidates.csv"
    candidates.to_csv(candidates_path, index=False)

    iteration_results: list[WindowResult] = []
    best_artifacts: dict[str, dict] = {}
    grids = iteration_grid(args.quick)
    for iteration, config in enumerate(grids, start=1):
        iteration_dir = root / "checkpoints" / f"{version}-iteration-{iteration:02d}"
        iteration_dir.mkdir(parents=True, exist_ok=True)
        window_results, artifacts = run_walk_forward_iteration(
            candidates=candidates,
            iteration=iteration,
            config=config,
            symbols=args.symbols,
            train_months=args.train_months,
            test_months=args.test_months,
            step_months=args.step_months,
            max_holding_hours=args.max_holding_hours,
            fee_bps=args.fee_bps,
            slippage_bps=args.slippage_bps,
        )
        iteration_results.extend(window_results)
        summary = summarize_window_results(window_results)
        (root / "metrics" / f"{version}-iteration-{iteration:02d}.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
        if is_better(summary, best_artifacts.get("summary")):
            best_artifacts = {
                "summary": summary,
                "config": config,
                "models": train_final_artifacts(candidates, config, args.symbols),
            }
        if summary.get("winRate", 0.0) >= 0.60 and summary.get("trades", 0) >= 50:
            break

    metrics_frame = pd.DataFrame([asdict(result) for result in iteration_results])
    metrics_path = root / "metrics" / f"{version}-walk-forward-metrics.csv"
    metrics_frame.to_csv(metrics_path, index=False)

    final_summary = best_artifacts.get("summary", {})
    metadata = {
        "modelVersion": version,
        "createdAt": datetime.now(UTC).isoformat(),
        "artifactRoot": str(root),
        "candidateRows": int(len(candidates)),
        "featureColumns": FEATURE_COLUMNS,
        "directions": list(DIRECTIONS),
        "summary": final_summary,
        "recommendedThresholds": best_artifacts.get("config", {}).get("thresholds", {}),
        "config": best_artifacts.get("config", {}),
        "storagePolicy": {
            "root": str(root),
            "temp": str(root / "tmp"),
            "blockedRoots": ["C:\\", "%TEMP%", "%TMP%", "AppData temporary folders", "Docker ephemeral folders"],
        },
        "runtime": {"python": platform.python_version(), "platform": platform.platform()},
    }
    artifact_path = root / "models" / f"{version}.joblib"
    joblib.dump({"metadata": metadata, "models": best_artifacts.get("models", {})}, artifact_path)
    metadata_path = root / "models" / f"{version}-metadata.json"
    metadata_path.write_text(json.dumps(metadata, indent=2), encoding="utf-8")

    feature_importance_path = root / "reports" / f"{version}-feature-importance.csv"
    write_feature_importance(best_artifacts.get("models", {}), candidates, feature_importance_path)
    report_path = root / "reports" / f"{version}-report.md"
    report_path.write_text(render_report(metadata, metrics_path, candidates_path, feature_importance_path), encoding="utf-8")
    export_latest_pointer(root, version, metadata_path, artifact_path, report_path)
    print(json.dumps({"metadata": str(metadata_path), "artifact": str(artifact_path), "metrics": str(metrics_path), "summary": final_summary}, indent=2))


def require_artifact_root(root: Path) -> Path:
    resolved = root.resolve()
    required = ARTIFACT_ROOT.resolve()
    if resolved != required and required not in resolved.parents:
        raise SystemExit(f"Refusing to write outside {required}: {resolved}")
    drive = os.statvfs(str(resolved.anchor)) if hasattr(os, "statvfs") else None
    free_bytes = shutil_free_bytes(resolved.anchor)
    free_gb = free_bytes / (1024**3)
    if free_gb < MIN_FREE_GB:
        raise SystemExit(f"E: has only {free_gb:.2f} GB free. Need at least {MIN_FREE_GB:.0f} GB.")
    for name in ["data", "models", "checkpoints", "logs", "metrics", "reports", "backtests", "exports", "tmp"]:
        (resolved / name).mkdir(parents=True, exist_ok=True)
    return resolved


def shutil_free_bytes(path: str) -> int:
    import shutil

    return shutil.disk_usage(path).free


def configure_storage(root: Path) -> None:
    tmp = root / "tmp"
    for key in ["TEMP", "TMP", "TMPDIR", "JOBLIB_TEMP_FOLDER"]:
        os.environ[key] = str(tmp)


def load_candles(input_directory: Path, symbols: list[str]) -> pd.DataFrame:
    frames = []
    for symbol in symbols:
        path = input_directory / f"{symbol.lower()}-3600.csv"
        if not path.exists():
            raise FileNotFoundError(f"Missing candle CSV: {path}")
        frame = pd.read_csv(path, parse_dates=["opened_at"])
        frame["symbol"] = symbol
        frames.append(frame)
    data = pd.concat(frames, ignore_index=True)
    data["opened_at"] = pd.to_datetime(data["opened_at"], utc=True)
    return data.dropna(subset=["open", "high", "low", "close", "volume"]).sort_values(["symbol", "opened_at"])


def build_features(candles: pd.DataFrame) -> pd.DataFrame:
    frames = []
    for symbol, raw in candles.groupby("symbol", sort=False):
        frame = raw.sort_values("opened_at").reset_index(drop=True).copy()
        frame = add_core_indicators(frame)
        frame = add_structure(frame)
        frame = add_context(frame)
        frame = add_rule_scores(frame)
        frame = add_regime(frame)
        frame["symbol"] = symbol
        frames.append(frame)
    data = pd.concat(frames, ignore_index=True)
    data = data.replace([np.inf, -np.inf], np.nan)
    for candidate_feature in ["stop_distance_percent", "reward_risk", "sr_quality"]:
        data[candidate_feature] = 0.0
    data = data.dropna(subset=FEATURE_COLUMNS + ["open", "high", "low", "close"])
    return data.sort_values(["symbol", "opened_at"]).reset_index(drop=True)


def add_core_indicators(frame: pd.DataFrame) -> pd.DataFrame:
    close = frame["close"].astype(float)
    high = frame["high"].astype(float)
    low = frame["low"].astype(float)
    volume = frame["volume"].astype(float)
    frame["ema_20"] = close.ewm(span=20, adjust=False).mean()
    frame["ema_50"] = close.ewm(span=50, adjust=False).mean()
    frame["ema_200"] = close.ewm(span=200, adjust=False).mean()
    frame["ema_20_distance"] = percent_distance(close, frame["ema_20"])
    frame["ema_50_distance"] = percent_distance(close, frame["ema_50"])
    frame["ema_200_distance"] = percent_distance(close, frame["ema_200"])
    frame["ema_20_50_distance"] = percent_distance(frame["ema_20"], frame["ema_50"])
    frame["ema_50_200_distance"] = percent_distance(frame["ema_50"], frame["ema_200"])
    frame["rsi_7"] = rsi(close, 7)
    frame["rsi_14"] = rsi(close, 14)
    frame["rsi_21"] = rsi(close, 21)
    frame["rsi_delta"] = frame["rsi_14"].diff()
    fast = close.ewm(span=12, adjust=False).mean()
    slow = close.ewm(span=26, adjust=False).mean()
    frame["macd_line"] = fast - slow
    frame["macd_signal"] = frame["macd_line"].ewm(span=9, adjust=False).mean()
    frame["macd_histogram"] = frame["macd_line"] - frame["macd_signal"]
    frame["macd_histogram_delta"] = frame["macd_histogram"].diff()
    rsi_min = frame["rsi_14"].rolling(14).min()
    rsi_max = frame["rsi_14"].rolling(14).max()
    frame["stoch_rsi"] = ((frame["rsi_14"] - rsi_min) / (rsi_max - rsi_min).replace(0, np.nan)).fillna(0.5)
    frame["roc_6"] = close.pct_change(6) * 100.0
    frame["roc_12"] = close.pct_change(12) * 100.0
    frame["roc_24"] = close.pct_change(24) * 100.0
    frame["momentum_accel"] = frame["roc_6"] - frame["roc_12"]
    tr = true_range(high, low, close)
    frame["atr"] = tr.rolling(14).mean()
    frame["atr_percent"] = frame["atr"] / close * 100.0
    frame["atr_percentile_120"] = rolling_percentile(frame["atr_percent"], 120)
    mid = close.rolling(20).mean()
    std = close.rolling(20).std()
    frame["bb_width"] = ((mid + 2 * std) - (mid - 2 * std)) / close * 100.0
    frame["realized_vol_24"] = close.pct_change().rolling(24).std() * math.sqrt(24) * 100.0
    plus_di, minus_di, adx = directional_indicators(high, low, close, frame["atr"], 14)
    frame["plus_di"] = plus_di
    frame["minus_di"] = minus_di
    frame["adx_14"] = adx
    frame["trend_strength"] = (frame["adx_14"].clip(0, 60) / 60.0) * np.sign(frame["ema_20_50_distance"])
    frame["relative_volume_20"] = volume / volume.rolling(20).mean()
    frame["volume_spike"] = (frame["relative_volume_20"] >= 1.8).astype(int)
    obv = np.sign(close.diff()).fillna(0) * volume
    frame["obv"] = obv.cumsum()
    frame["obv_slope_24"] = percent_distance(frame["obv"], frame["obv"].shift(24)).replace([np.inf, -np.inf], 0)
    frame["vwap_24"] = ((close * volume).rolling(24).sum() / volume.rolling(24).sum()).replace([np.inf, -np.inf], np.nan)
    frame["vwap_distance"] = percent_distance(close, frame["vwap_24"])
    frame = add_candles(frame)
    return add_higher_timeframe_alignment(frame)


def add_higher_timeframe_alignment(frame: pd.DataFrame) -> pd.DataFrame:
    indexed = frame.set_index("opened_at")
    four_h = indexed["close"].resample("4h").last().dropna()
    one_d = indexed["close"].resample("1D").last().dropna()
    four_h_align = np.sign(four_h.ewm(span=20, adjust=False).mean() - four_h.ewm(span=50, adjust=False).mean())
    one_d_align = np.sign(one_d.ewm(span=20, adjust=False).mean() - one_d.ewm(span=50, adjust=False).mean())
    frame["htf_4h_ema_alignment"] = four_h_align.reindex(indexed.index, method="ffill").to_numpy()
    frame["htf_1d_ema_alignment"] = one_d_align.reindex(indexed.index, method="ffill").to_numpy()
    return frame


def add_structure(frame: pd.DataFrame) -> pd.DataFrame:
    close = frame["close"]
    high = frame["high"]
    low = frame["low"]
    frame["nearest_support"] = low.shift(1).rolling(80).min()
    frame["nearest_resistance"] = high.shift(1).rolling(80).max()
    frame["major_support"] = low.shift(1).rolling(240).min()
    frame["major_resistance"] = high.shift(1).rolling(240).max()
    frame["support_distance"] = percent_distance(close, frame["nearest_support"])
    frame["resistance_distance"] = percent_distance(frame["nearest_resistance"], close)
    frame["major_support_distance"] = percent_distance(close, frame["major_support"])
    frame["major_resistance_distance"] = percent_distance(frame["major_resistance"], close)
    pivot = (high.shift(1) + low.shift(1) + close.shift(1)) / 3.0
    frame["pivot_distance"] = percent_distance(close, pivot)
    swing_high = high.shift(1).rolling(80).max()
    swing_low = low.shift(1).rolling(80).min()
    swing_range = (swing_high - swing_low).replace(0, np.nan)
    retracement = (close - swing_low) / swing_range
    frame["fib_zone"] = ((retracement >= 0.382) & (retracement <= 0.786)).astype(int)
    hh = high > high.shift(1).rolling(20).max()
    ll = low < low.shift(1).rolling(20).min()
    frame["bos_up"] = (close > high.shift(1).rolling(40).max()).astype(int)
    frame["bos_down"] = (close < low.shift(1).rolling(40).min()).astype(int)
    frame["choch_up"] = ((frame["bos_up"] == 1) & (ll.shift(1).rolling(12).max() == 1)).astype(int)
    frame["choch_down"] = ((frame["bos_down"] == 1) & (hh.shift(1).rolling(12).max() == 1)).astype(int)
    frame["structure_score"] = (hh.astype(int).rolling(20).sum() - ll.astype(int).rolling(20).sum()) / 20.0
    return frame


def add_candles(frame: pd.DataFrame) -> pd.DataFrame:
    body = (frame["close"] - frame["open"]).abs()
    candle_range = (frame["high"] - frame["low"]).replace(0, np.nan)
    upper = frame["high"] - frame[["open", "close"]].max(axis=1)
    lower = frame[["open", "close"]].min(axis=1) - frame["low"]
    previous_open = frame["open"].shift(1)
    previous_close = frame["close"].shift(1)
    frame["latest_green"] = (frame["close"] > frame["open"]).astype(int)
    frame["latest_red"] = (frame["close"] < frame["open"]).astype(int)
    frame["bullish_engulfing"] = ((frame["close"] > frame["open"]) & (previous_close < previous_open) & (frame["open"] <= previous_close) & (frame["close"] >= previous_open)).astype(int)
    frame["bearish_engulfing"] = ((frame["close"] < frame["open"]) & (previous_close > previous_open) & (frame["open"] >= previous_close) & (frame["close"] <= previous_open)).astype(int)
    frame["pin_bar_bull"] = ((lower >= candle_range * 0.5) & (body <= candle_range * 0.35)).astype(int)
    frame["pin_bar_bear"] = ((upper >= candle_range * 0.5) & (body <= candle_range * 0.35)).astype(int)
    frame["doji"] = (body <= candle_range * 0.1).astype(int)
    frame["body_percent"] = body / frame["close"] * 100.0
    frame["upper_wick_percent"] = upper / frame["close"] * 100.0
    frame["lower_wick_percent"] = lower / frame["close"] * 100.0
    return frame


def add_context(frame: pd.DataFrame) -> pd.DataFrame:
    opened = pd.to_datetime(frame["opened_at"], utc=True)
    hour = opened.dt.hour
    day = opened.dt.dayofweek
    frame["hour_sin"] = np.sin(2 * np.pi * hour / 24.0)
    frame["hour_cos"] = np.cos(2 * np.pi * hour / 24.0)
    frame["day_sin"] = np.sin(2 * np.pi * day / 7.0)
    frame["day_cos"] = np.cos(2 * np.pi * day / 7.0)
    frame["session_asia"] = ((hour >= 0) & (hour < 8)).astype(int)
    frame["session_europe"] = ((hour >= 7) & (hour < 16)).astype(int)
    frame["session_us"] = ((hour >= 13) & (hour < 22)).astype(int)
    frame["funding_period"] = (hour.isin([0, 8, 16])).astype(int)
    return frame


def add_rule_scores(frame: pd.DataFrame) -> pd.DataFrame:
    frame["long_score"] = 0
    frame["long_score"] += np.where((frame["ema_20_distance"] >= 0) & (frame["ema_20_50_distance"] >= 0), 22, 0)
    frame["long_score"] += np.where((frame["macd_line"] >= frame["macd_signal"]) & (frame["macd_histogram_delta"] > 0), 14, 0)
    frame["long_score"] += np.where((frame["rsi_14"] >= 35) & (frame["rsi_delta"] > 0), 8, 0)
    frame["long_score"] += np.where(frame["major_resistance_distance"] >= 2.0, 10, 0)
    frame["long_score"] += np.where(frame["htf_4h_ema_alignment"] > 0, 12, 0)
    frame["long_score"] += np.where(frame["htf_1d_ema_alignment"] >= 0, 8, 0)
    frame["long_score"] += np.where((frame["latest_green"] == 1) | (frame["bullish_engulfing"] == 1) | (frame["pin_bar_bull"] == 1), 7, 0)
    frame["long_score"] += np.where(frame["relative_volume_20"] >= 0.7, 4, 0)
    frame["short_score"] = 0
    frame["short_score"] += np.where((frame["ema_20_distance"] <= 0) & (frame["ema_20_50_distance"] <= 0), 22, 0)
    frame["short_score"] += np.where((frame["macd_line"] <= frame["macd_signal"]) & (frame["macd_histogram_delta"] < 0), 14, 0)
    frame["short_score"] += np.where((frame["rsi_14"] <= 65) & (frame["rsi_delta"] < 0), 8, 0)
    frame["short_score"] += np.where(frame["major_support_distance"] >= 2.0, 10, 0)
    frame["short_score"] += np.where(frame["htf_4h_ema_alignment"] < 0, 12, 0)
    frame["short_score"] += np.where(frame["htf_1d_ema_alignment"] <= 0, 8, 0)
    frame["short_score"] += np.where((frame["latest_red"] == 1) | (frame["bearish_engulfing"] == 1) | (frame["pin_bar_bear"] == 1), 7, 0)
    frame["short_score"] += np.where(frame["relative_volume_20"] >= 0.7, 4, 0)
    frame["score_gap"] = frame["long_score"] - frame["short_score"]
    return frame


def add_regime(frame: pd.DataFrame) -> pd.DataFrame:
    frame["regime_trending"] = ((frame["adx_14"] >= 20) & (frame["atr_percentile_120"].between(0.2, 0.9))).astype(int)
    frame["regime_sideways"] = ((frame["adx_14"] < 18) & (frame["bb_width"] < frame["bb_width"].rolling(120).median())).astype(int)
    frame["regime_high_volatility"] = (frame["atr_percentile_120"] >= 0.9).astype(int)
    frame["regime_low_volatility"] = (frame["atr_percentile_120"] <= 0.1).astype(int)
    frame["regime_crash"] = ((frame["roc_12"] <= -5.0) | (frame["roc_24"] <= -8.0)).astype(int)
    return frame


def build_candidates(features: pd.DataFrame, reward_risks: list[float], max_holding_hours: int, fee_bps: float, slippage_bps: float) -> pd.DataFrame:
    rows = []
    fee = fee_bps / 10_000.0
    slippage = slippage_bps / 10_000.0
    for symbol, frame in features.groupby("symbol", sort=False):
        frame = frame.reset_index(drop=True)
        for index in range(0, len(frame) - max_holding_hours):
            row = frame.iloc[index]
            if is_unfavorable_regime(row):
                continue
            future = frame.iloc[index + 1 : index + 1 + max_holding_hours]
            for direction in DIRECTIONS:
                if not direction_allowed(row, direction):
                    continue
                for reward_risk in reward_risks:
                    plan = make_plan(row, direction, reward_risk, slippage)
                    if plan is None:
                        continue
                    outcome, result_r, holding_hours = simulate_plan(direction, plan, future, fee, slippage)
                    model_features = row[["symbol", "opened_at", "open", "high", "low", "close"] + FEATURE_COLUMNS].to_dict()
                    model_features["stop_distance_percent"] = abs(plan["entry"] - plan["stop_loss"]) / plan["entry"] * 100.0
                    model_features["reward_risk"] = abs(plan["take_profit"] - plan["entry"]) / max(abs(plan["entry"] - plan["stop_loss"]), plan["entry"] * 0.0025)
                    model_features["sr_quality"] = sr_quality(row, direction)
                    rows.append(
                        {
                            **model_features,
                            "direction": direction,
                            "label_win": int(outcome == "TARGET_HIT"),
                            "label_outcome": outcome,
                            "label_result_r": result_r,
                            "label_holding_hours": holding_hours,
                            "entry": plan["entry"],
                            "stop_loss": plan["stop_loss"],
                            "take_profit": plan["take_profit"],
                            "reward_risk_candidate": reward_risk,
                        },
                    )
    data = pd.DataFrame(rows)
    return data.replace([np.inf, -np.inf], np.nan).dropna(subset=FEATURE_COLUMNS + ["label_win"]).reset_index(drop=True)


def is_unfavorable_regime(row: pd.Series) -> bool:
    return bool(row["regime_sideways"] == 1 or row["regime_high_volatility"] == 1 or row["regime_low_volatility"] == 1 or row["regime_crash"] == 1)


def direction_allowed(row: pd.Series, direction: str) -> bool:
    if direction == "LONG":
        return bool(
            row["long_score"] >= 55
            and row["score_gap"] >= 15
            and row["htf_4h_ema_alignment"] > 0
            and row["htf_1d_ema_alignment"] >= 0
            and row["major_resistance_distance"] >= 1.5
            and row["adx_14"] >= 18
        )
    return bool(
        row["short_score"] >= 55
        and row["score_gap"] <= -15
        and row["htf_4h_ema_alignment"] < 0
        and row["htf_1d_ema_alignment"] <= 0
        and row["major_support_distance"] >= 1.5
        and row["adx_14"] >= 18
    )


def sr_quality(row: pd.Series, direction: str) -> float:
    if direction == "LONG":
        return float(min(max(row["major_resistance_distance"] / 4.0, 0.0), 2.0))
    return float(min(max(row["major_support_distance"] / 4.0, 0.0), 2.0))


def make_plan(row: pd.Series, direction: str, reward_risk: float, slippage: float) -> dict | None:
    close = float(row["close"])
    atr = float(row["atr_percent"]) / 100.0 * close
    if not np.isfinite(atr) or atr <= 0:
        return None
    if direction == "LONG":
        entry = close * (1 + slippage)
        support_stop = float(row["nearest_support"]) if "nearest_support" in row and pd.notna(row["nearest_support"]) else close - 1.4 * atr
        stop = min(close - 0.8 * atr, support_stop) * (1 - slippage)
        risk = entry - stop
        resistance = float(row["major_resistance"]) if "major_resistance" in row and pd.notna(row["major_resistance"]) else entry + risk * reward_risk
        target = min(entry + risk * reward_risk, resistance * (1 - slippage))
    else:
        entry = close * (1 - slippage)
        resistance_stop = float(row["nearest_resistance"]) if "nearest_resistance" in row and pd.notna(row["nearest_resistance"]) else close + 1.4 * atr
        stop = max(close + 0.8 * atr, resistance_stop) * (1 + slippage)
        risk = stop - entry
        support = float(row["major_support"]) if "major_support" in row and pd.notna(row["major_support"]) else entry - risk * reward_risk
        target = max(entry - risk * reward_risk, support * (1 + slippage))
    if risk <= close * 0.0025:
        return None
    actual_rr = abs(target - entry) / risk
    if actual_rr < reward_risk * 0.75:
        return None
    return {"entry": entry, "stop_loss": stop, "take_profit": target}


def run_walk_forward_iteration(
    candidates: pd.DataFrame,
    iteration: int,
    config: dict,
    symbols: list[str],
    train_months: int,
    test_months: int,
    step_months: int,
    max_holding_hours: int,
    fee_bps: float,
    slippage_bps: float,
) -> tuple[list[WindowResult], dict]:
    results = []
    artifacts = {}
    for symbol in symbols:
        for direction in DIRECTIONS:
            data = candidates[(candidates["symbol"] == symbol) & (candidates["direction"] == direction) & (candidates["reward_risk_candidate"] == config["reward_risk"])].copy()
            if len(data) < 500 or data["label_win"].nunique() < 2:
                continue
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
                if len(train) < 250 or len(test) < 10 or train["label_win"].nunique() < 2:
                    train_start += pd.DateOffset(months=step_months)
                    continue
                model = fit_classifier(train, config)
                probabilities = model.predict_proba(test[FEATURE_COLUMNS])[:, 1]
                selected = select_non_overlapping(test, probabilities, config["threshold"], max_holding_hours)
                trades = [
                    TradeResult(
                        symbol=symbol,
                        direction=direction,
                        opened_at=str(row.opened_at),
                        confidence=float(row.confidence),
                        outcome=str(row.label_outcome),
                        result_r=float(row.label_result_r),
                        holding_hours=int(row.label_holding_hours),
                    )
                    for row in selected.itertuples(index=False)
                ]
                results.append(make_window_result(iteration, symbol, direction, config, train, test, trades))
                train_start += pd.DateOffset(months=step_months)
            artifacts[f"{symbol}:{direction}"] = fit_classifier(data, config)
    return results, artifacts


def fit_classifier(data: pd.DataFrame, config: dict):
    base = make_model(config["model_family"], config["params"])
    pipeline = Pipeline([("scaler", StandardScaler()), ("model", base)])
    calibration_cv = 3 if len(data) >= 900 and data["label_win"].value_counts().min() >= 3 else 2
    model = CalibratedClassifierCV(pipeline, method="sigmoid", cv=calibration_cv)
    model.fit(data[FEATURE_COLUMNS], data["label_win"])
    return model


def make_model(model_family: str, params: dict):
    if model_family == "gradient-boosting":
        return GradientBoostingClassifier(random_state=42, **params)
    return RandomForestClassifier(random_state=42, class_weight="balanced_subsample", n_jobs=-1, **params)


def select_non_overlapping(test: pd.DataFrame, probabilities: np.ndarray, threshold: float, max_holding_hours: int) -> pd.DataFrame:
    data = test.copy().reset_index(drop=True)
    data["confidence"] = probabilities
    data = data[data["confidence"] >= threshold]
    selected = []
    next_allowed = pd.Timestamp("1900-01-01T00:00:00Z")
    for _, row in data.sort_values(["opened_at", "confidence"], ascending=[True, False]).iterrows():
        opened = pd.Timestamp(row["opened_at"])
        if opened < next_allowed:
            continue
        selected.append(row)
        next_allowed = opened + pd.Timedelta(hours=min(int(row["label_holding_hours"]), max_holding_hours))
    return pd.DataFrame(selected)


def make_window_result(iteration: int, symbol: str, direction: str, config: dict, train: pd.DataFrame, test: pd.DataFrame, trades: list[TradeResult]) -> WindowResult:
    wins = sum(1 for trade in trades if trade.outcome == "TARGET_HIT")
    losses = sum(1 for trade in trades if trade.outcome == "STOP_HIT")
    expired = sum(1 for trade in trades if trade.outcome == "EXPIRED")
    result_rs = [trade.result_r for trade in trades]
    return WindowResult(
        iteration=iteration,
        symbol=symbol,
        direction=direction,
        model_family=config["model_family"],
        threshold=config["threshold"],
        reward_risk=config["reward_risk"],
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
        profit_factor=profit_factor(result_rs),
        expectancy_r=float(np.mean(result_rs)) if result_rs else 0.0,
        total_r=float(np.sum(result_rs)) if result_rs else 0.0,
        max_drawdown_r=max_drawdown(result_rs),
        average_confidence=float(np.mean([trade.confidence for trade in trades])) if trades else 0.0,
    )


def train_final_artifacts(candidates: pd.DataFrame, config: dict, symbols: list[str]) -> dict:
    artifacts = {}
    for symbol in symbols:
        for direction in DIRECTIONS:
            data = candidates[(candidates["symbol"] == symbol) & (candidates["direction"] == direction) & (candidates["reward_risk_candidate"] == config["reward_risk"])]
            if len(data) >= 500 and data["label_win"].nunique() == 2:
                artifacts[f"{symbol}:{direction}"] = fit_classifier(data, config)
    return artifacts


def iteration_grid(quick: bool) -> list[dict]:
    thresholds = [0.55, 0.6, 0.65, 0.7, 0.75, 0.8, 0.85]
    reward_risks = [0.5, 0.65, 0.8, 1.0]
    if quick:
        thresholds = [0.6, 0.7, 0.8]
        reward_risks = [0.5, 0.65, 0.8]
    rf_params = [
        {"n_estimators": 240, "max_depth": 6, "min_samples_leaf": 18, "max_features": "sqrt"},
        {"n_estimators": 360, "max_depth": 8, "min_samples_leaf": 14, "max_features": "sqrt"},
    ]
    gb_params = [{"n_estimators": 180, "max_depth": 2, "learning_rate": 0.04, "min_samples_leaf": 20}]
    configs = []
    for reward_risk in reward_risks:
        for threshold in thresholds:
            for params in rf_params:
                configs.append({"model_family": "random-forest", "params": params, "threshold": threshold, "thresholds": {"default": threshold}, "reward_risk": reward_risk})
            for params in ([] if quick else gb_params):
                configs.append({"model_family": "gradient-boosting", "params": params, "threshold": threshold, "thresholds": {"default": threshold}, "reward_risk": reward_risk})
    return configs


def is_better(candidate: dict, incumbent: dict | None) -> bool:
    if not candidate:
        return False
    if incumbent is None:
        return True
    candidate_score = candidate.get("winRate", 0) * 100 + candidate.get("profitFactor", 0) * 8 + min(candidate.get("trades", 0), 400) * 0.02 + candidate.get("totalR", 0) * 0.1
    incumbent_score = incumbent.get("winRate", 0) * 100 + incumbent.get("profitFactor", 0) * 8 + min(incumbent.get("trades", 0), 400) * 0.02 + incumbent.get("totalR", 0) * 0.1
    return candidate_score > incumbent_score


def summarize_window_results(results: Iterable[WindowResult]) -> dict:
    rows = list(results)
    wins = sum(row.wins for row in rows)
    losses = sum(row.losses for row in rows)
    expired = sum(row.expired for row in rows)
    total_r = sum(row.total_r for row in rows)
    trades = sum(row.trades for row in rows)
    gross_profit = sum(max(row.total_r, 0.0) for row in rows)
    gross_loss = abs(sum(min(row.total_r, 0.0) for row in rows))
    by_symbol = {}
    for symbol in sorted({row.symbol for row in rows}):
        symbol_rows = [row for row in rows if row.symbol == symbol]
        symbol_wins = sum(row.wins for row in symbol_rows)
        symbol_losses = sum(row.losses for row in symbol_rows)
        by_symbol[symbol] = {
            "trades": int(sum(row.trades for row in symbol_rows)),
            "wins": int(symbol_wins),
            "losses": int(symbol_losses),
            "expired": int(sum(row.expired for row in symbol_rows)),
            "winRate": symbol_wins / (symbol_wins + symbol_losses) if symbol_wins + symbol_losses else 0.0,
            "totalR": float(sum(row.total_r for row in symbol_rows)),
        }
    return {
        "windows": len(rows),
        "trades": int(trades),
        "wins": int(wins),
        "losses": int(losses),
        "expired": int(expired),
        "winRate": wins / (wins + losses) if wins + losses else 0.0,
        "profitFactor": gross_profit / gross_loss if gross_loss else (999.0 if gross_profit > 0 else 0.0),
        "expectancyR": total_r / trades if trades else 0.0,
        "totalR": float(total_r),
        "maxDrawdownR": float(max([row.max_drawdown_r for row in rows], default=0.0)),
        "averageConfidence": float(np.average([row.average_confidence for row in rows], weights=[max(row.trades, 1) for row in rows])) if rows else 0.0,
        "bySymbol": by_symbol,
    }


def write_feature_importance(models: dict, candidates: pd.DataFrame, output_path: Path) -> None:
    rows = []
    for key, model in models.items():
        symbol, direction = key.split(":")
        sample = candidates[(candidates["symbol"] == symbol) & (candidates["direction"] == direction)].tail(1000)
        if len(sample) < 100 or sample["label_win"].nunique() < 2:
            continue
        try:
            result = permutation_importance(model, sample[FEATURE_COLUMNS], sample["label_win"], n_repeats=3, random_state=42, n_jobs=-1)
            for feature, importance in zip(FEATURE_COLUMNS, result.importances_mean):
                rows.append({"model": key, "feature": feature, "importance": float(importance)})
        except Exception as exc:
            rows.append({"model": key, "feature": "__importance_error__", "importance": 0.0, "error": str(exc)})
    pd.DataFrame(rows).to_csv(output_path, index=False)


def render_report(metadata: dict, metrics_path: Path, candidates_path: Path, feature_importance_path: Path) -> str:
    summary = metadata.get("summary", {})
    return f"""# Selective Heavy Hourly Training Report

Generated: {metadata["createdAt"]}

## Storage

All generated artifacts are under `{metadata["artifactRoot"]}`. Temporary output is forced to `{metadata["storagePolicy"]["temp"]}`.

## Best Validation Summary

- Win rate: {summary.get("winRate", 0.0):.2%}
- Trades: {summary.get("trades", 0)}
- Wins: {summary.get("wins", 0)}
- Losses: {summary.get("losses", 0)}
- Expired: {summary.get("expired", 0)}
- Profit factor: {summary.get("profitFactor", 0.0):.2f}
- Expectancy: {summary.get("expectancyR", 0.0):.3f} R/trade
- Total R: {summary.get("totalR", 0.0):.2f}
- Max drawdown: {summary.get("maxDrawdownR", 0.0):.2f} R
- Average confidence: {summary.get("averageConfidence", 0.0):.2%}

## Files

- Candidates: `{candidates_path}`
- Walk-forward metrics: `{metrics_path}`
- Feature importance: `{feature_importance_path}`

## Notes

This selective model rejects unfavorable regimes and most weak setups. It should stay research-only until live inference is bridged and paper trading confirms the behavior.
"""


def export_latest_pointer(root: Path, version: str, metadata_path: Path, artifact_path: Path, report_path: Path) -> None:
    latest = {"modelVersion": version, "metadata": str(metadata_path), "artifact": str(artifact_path), "report": str(report_path)}
    (root / "exports" / "latest-selective-model.json").write_text(json.dumps(latest, indent=2), encoding="utf-8")


def simulate_plan(direction: str, plan: dict, future: pd.DataFrame, fee: float, slippage: float) -> tuple[str, float, int]:
    entry = plan["entry"]
    stop = plan["stop_loss"]
    target = plan["take_profit"]
    risk = max(abs(entry - stop), entry * 0.0025)
    for offset, candle in enumerate(future.itertuples(index=False), start=1):
        if direction == "LONG":
            stop_hit = candle.low <= stop
            target_hit = candle.high >= target
            result = (target - entry) / risk if target_hit else (stop - entry) / risk
        else:
            stop_hit = candle.high >= stop
            target_hit = candle.low <= target
            result = (entry - target) / risk if target_hit else (entry - stop) / risk
        if stop_hit or target_hit:
            return ("STOP_HIT" if stop_hit else "TARGET_HIT", result - fee / max(risk / entry, 0.0001), offset)
    exit_price = float(future.iloc[-1]["close"])
    result = (exit_price - entry) / risk if direction == "LONG" else (entry - exit_price) / risk
    return "EXPIRED", result - fee / max(risk / entry, 0.0001), len(future)


def percent_distance(a: pd.Series | float, b: pd.Series | float) -> pd.Series:
    return ((a - b) / b.replace(0, np.nan) if isinstance(b, pd.Series) else (a - b) / b) * 100.0


def rsi(close: pd.Series, period: int) -> pd.Series:
    delta = close.diff()
    gains = delta.clip(lower=0).rolling(period).mean()
    losses = (-delta.clip(upper=0)).rolling(period).mean()
    rs = gains / losses.replace(0, np.nan)
    return (100.0 - (100.0 / (1.0 + rs))).fillna(50.0)


def true_range(high: pd.Series, low: pd.Series, close: pd.Series) -> pd.Series:
    return pd.concat([(high - low), (high - close.shift()).abs(), (low - close.shift()).abs()], axis=1).max(axis=1)


def directional_indicators(high: pd.Series, low: pd.Series, close: pd.Series, atr: pd.Series, period: int) -> tuple[pd.Series, pd.Series, pd.Series]:
    up_move = high.diff()
    down_move = -low.diff()
    plus_dm = np.where((up_move > down_move) & (up_move > 0), up_move, 0.0)
    minus_dm = np.where((down_move > up_move) & (down_move > 0), down_move, 0.0)
    plus_di = 100 * pd.Series(plus_dm, index=high.index).rolling(period).mean() / atr
    minus_di = 100 * pd.Series(minus_dm, index=high.index).rolling(period).mean() / atr
    dx = ((plus_di - minus_di).abs() / (plus_di + minus_di).replace(0, np.nan)) * 100
    return plus_di, minus_di, dx.rolling(period).mean().fillna(0)


def rolling_percentile(series: pd.Series, window: int) -> pd.Series:
    return series.rolling(window).apply(lambda values: pd.Series(values).rank(pct=True).iloc[-1], raw=False)


def profit_factor(values: list[float]) -> float:
    gross_profit = sum(value for value in values if value > 0)
    gross_loss = abs(sum(value for value in values if value < 0))
    return gross_profit / gross_loss if gross_loss else (999.0 if gross_profit > 0 else 0.0)


def max_drawdown(values: list[float]) -> float:
    equity = np.cumsum(values) if values else np.array([])
    if len(equity) == 0:
        return 0.0
    peak = np.maximum.accumulate(equity)
    return float(np.max(peak - equity))


if __name__ == "__main__":
    main()
