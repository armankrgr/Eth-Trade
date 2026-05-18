import argparse
import csv
import json
import math
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
from statistics import mean


@dataclass(frozen=True)
class Candle:
    symbol: str
    source: str
    interval_seconds: int
    opened_at: datetime
    open: float
    high: float
    low: float
    close: float
    volume: float


@dataclass(frozen=True)
class Signal:
    direction: str
    score: int
    entry: float
    stop: float
    target: float
    support: float | None
    resistance: float | None


@dataclass(frozen=True)
class AnalysisPoint:
    index: int
    symbol: str
    opened_at: datetime
    price: float
    volume: float
    long_score: int
    short_score: int
    support: float | None
    resistance: float | None


@dataclass(frozen=True)
class Trade:
    symbol: str
    direction: str
    score: int
    entry_time: str
    exit_time: str
    entry: float
    stop: float
    target: float
    outcome: str
    result_r: float
    holding_hours: int


def load_candles(path: Path) -> list[Candle]:
    with path.open(newline="", encoding="utf-8-sig") as handle:
        rows = csv.DictReader(handle)
        candles = [
            Candle(
                symbol=row["symbol"],
                source=row["source"],
                interval_seconds=int(row["interval_seconds"]),
                opened_at=datetime.fromisoformat(row["opened_at"].replace("Z", "+00:00")),
                open=float(row["open"]),
                high=float(row["high"]),
                low=float(row["low"]),
                close=float(row["close"]),
                volume=float(row["volume"]),
            )
            for row in rows
        ]
    return sorted(candles, key=lambda candle: candle.opened_at)


def simple_ma(values: list[float], period: int) -> float:
    return mean(values[-period:])


def ema_series(values: list[float], period: int) -> list[float]:
    if len(values) < period:
        return []
    multiplier = 2.0 / (period + 1)
    result = [mean(values[:period])]
    for value in values[period:]:
        result.append((value - result[-1]) * multiplier + result[-1])
    return result


def rsi(values: list[float], period: int = 14) -> tuple[float, float]:
    series = []
    for index in range(period, len(values)):
        window = values[index - period : index + 1]
        gains = 0.0
        losses = 0.0
        for current, previous in zip(window[1:], window[:-1]):
            change = current - previous
            if change >= 0:
                gains += change
            else:
                losses -= change
        average_gain = gains / period
        average_loss = losses / period
        series.append(100.0 if average_loss == 0 else 100.0 - (100.0 / (1.0 + average_gain / average_loss)))
    if len(series) < 2:
        return 50.0, 50.0
    return series[-1], series[-2]


def macd(values: list[float]) -> tuple[float, float, float, float]:
    fast = ema_series(values, 12)
    slow = ema_series(values, 26)
    if len(fast) < len(slow) or len(slow) < 10:
        return 0.0, 0.0, 0.0, 0.0
    offset = len(fast) - len(slow)
    macd_values = [fast[index + offset] - slow_value for index, slow_value in enumerate(slow)]
    signal_values = ema_series(macd_values, 9)
    if len(signal_values) < 2:
        return 0.0, 0.0, 0.0, 0.0
    current_macd = macd_values[-1]
    current_signal = signal_values[-1]
    previous_histogram = macd_values[-2] - signal_values[-2]
    return current_macd, current_signal, current_macd - current_signal, previous_histogram


def nearest_support_resistance(price: float, candles: list[Candle]) -> tuple[float | None, float | None]:
    recent = candles[-80:]
    support_candidates = []
    resistance_candidates = []
    for left, middle, right in zip(recent, recent[1:], recent[2:]):
        if middle.low < price and middle.low <= left.low and middle.low <= right.low:
            support_candidates.append(middle.low)
        if middle.high > price and middle.high >= left.high and middle.high >= right.high:
            resistance_candidates.append(middle.high)
    if not support_candidates:
        support_candidates = [candle.low for candle in recent if candle.low < price]
    if not resistance_candidates:
        resistance_candidates = [candle.high for candle in recent if candle.high > price]
    return (
        max(support_candidates) if support_candidates else None,
        min(resistance_candidates) if resistance_candidates else None,
    )


def build_signal(candles: list[Candle], min_score: int, score_gap: int, reward_risk: float) -> Signal | None:
    latest = candles[-1]
    price = latest.close
    closes = [candle.close for candle in candles]
    current_rsi, previous_rsi = rsi(closes)
    macd_line, macd_signal, histogram, previous_histogram = macd(closes)
    ma20 = simple_ma(closes, 20)
    ma50 = simple_ma(closes, 50)
    support, resistance = nearest_support_resistance(price, candles)

    long_score = 0
    long_score += 19 if price >= ma20 and ma20 >= ma50 else 0
    long_score += 16 if macd_line >= macd_signal and histogram > previous_histogram else 0
    long_score += 8 if previous_rsi < 30 <= current_rsi else 0
    long_score += 4 if current_rsi > previous_rsi and current_rsi >= 30 else 0
    long_score += 10 if resistance is None or ((resistance - price) / price) * 100.0 >= 2.0 else 0
    long_score += 4 if latest.close > latest.open else 0
    long_score += 3 if latest.volume > 0 else 0

    short_score = 0
    short_score += 19 if price < ma20 and ma20 < ma50 else 0
    short_score += 16 if macd_line < macd_signal and histogram < previous_histogram else 0
    short_score += 8 if previous_rsi > 70 >= current_rsi else 0
    short_score += 4 if current_rsi < previous_rsi else 0
    short_score += 10 if support is not None and ((price - support) / price) * 100.0 >= 3.0 else 0
    short_score += 5 if latest.close < latest.open else 0
    short_score += 3 if latest.volume > 0 else 0

    if long_score >= min_score and long_score >= short_score + score_gap:
        stop = support if support is not None and support < price else price * 0.985
        risk = max(price - stop, price * 0.005)
        target = price + risk * reward_risk
        return Signal("LONG", long_score, price, stop, target, support, resistance)
    if short_score >= min_score and short_score >= long_score + score_gap:
        stop = resistance if resistance is not None and resistance > price else price * 1.015
        risk = max(stop - price, price * 0.005)
        target = price - risk * reward_risk
        return Signal("SHORT", short_score, price, stop, target, support, resistance)
    return None


def build_analysis_points(candles: list[Candle]) -> list[AnalysisPoint]:
    points = []
    closes = [candle.close for candle in candles]
    fast_ema = ema_series(closes, 12)
    slow_ema = ema_series(closes, 26)
    macd_values = []
    if fast_ema and slow_ema:
        offset = len(fast_ema) - len(slow_ema)
        macd_values = [fast_ema[index + offset] - slow_value for index, slow_value in enumerate(slow_ema)]
    signal_values = ema_series(macd_values, 9) if macd_values else []
    for index in range(80, len(candles)):
        history = candles[max(0, index - 79) : index + 1]
        latest = candles[index]
        price = latest.close
        current_rsi, previous_rsi = rsi(closes[index - 15 : index + 1])
        macd_index = index - 25
        signal_index = index - 33
        if macd_index <= 0 or signal_index <= 0 or signal_index >= len(signal_values):
            macd_line, macd_signal, histogram, previous_histogram = 0.0, 0.0, 0.0, 0.0
        else:
            macd_line = macd_values[macd_index]
            macd_signal = signal_values[signal_index]
            histogram = macd_line - macd_signal
            previous_histogram = macd_values[macd_index - 1] - signal_values[signal_index - 1]
        ma20 = simple_ma(closes[index - 19 : index + 1], 20)
        ma50 = simple_ma(closes[index - 49 : index + 1], 50)
        support, resistance = nearest_support_resistance(price, history)

        long_score = 0
        long_score += 19 if price >= ma20 and ma20 >= ma50 else 0
        long_score += 16 if macd_line >= macd_signal and histogram > previous_histogram else 0
        long_score += 8 if previous_rsi < 30 <= current_rsi else 0
        long_score += 4 if current_rsi > previous_rsi and current_rsi >= 30 else 0
        long_score += 10 if resistance is None or ((resistance - price) / price) * 100.0 >= 2.0 else 0
        long_score += 4 if latest.close > latest.open else 0
        long_score += 3 if latest.volume > 0 else 0

        short_score = 0
        short_score += 19 if price < ma20 and ma20 < ma50 else 0
        short_score += 16 if macd_line < macd_signal and histogram < previous_histogram else 0
        short_score += 8 if previous_rsi > 70 >= current_rsi else 0
        short_score += 4 if current_rsi < previous_rsi else 0
        short_score += 10 if support is not None and ((price - support) / price) * 100.0 >= 3.0 else 0
        short_score += 5 if latest.close < latest.open else 0
        short_score += 3 if latest.volume > 0 else 0

        points.append(
            AnalysisPoint(
                index=index,
                symbol=latest.symbol,
                opened_at=latest.opened_at,
                price=price,
                volume=latest.volume,
                long_score=long_score,
                short_score=short_score,
                support=support,
                resistance=resistance,
            )
        )
    return points


def signal_from_point(point: AnalysisPoint, min_score: int, score_gap: int, reward_risk: float) -> Signal | None:
    price = point.price
    if point.long_score >= min_score and point.long_score >= point.short_score + score_gap:
        stop = point.support if point.support is not None and point.support < price else price * 0.985
        risk = max(price - stop, price * 0.005)
        return Signal("LONG", point.long_score, price, stop, price + risk * reward_risk, point.support, point.resistance)
    if point.short_score >= min_score and point.short_score >= point.long_score + score_gap:
        stop = point.resistance if point.resistance is not None and point.resistance > price else price * 1.015
        risk = max(stop - price, price * 0.005)
        return Signal("SHORT", point.short_score, price, stop, price - risk * reward_risk, point.support, point.resistance)
    return None


def simulate(symbol: str, signal: Signal, future: list[Candle]) -> Trade:
    risk = max(abs(signal.entry - signal.stop), signal.entry * 0.005)
    for offset, candle in enumerate(future, start=1):
        if signal.direction == "LONG":
            stop_hit = candle.low <= signal.stop
            target_hit = candle.high >= signal.target
        else:
            stop_hit = candle.high >= signal.stop
            target_hit = candle.low <= signal.target
        if stop_hit or target_hit:
            outcome = "STOP_HIT" if stop_hit else "TARGET_HIT"
            exit_price = signal.stop if stop_hit else signal.target
            result_r = (exit_price - signal.entry) / risk if signal.direction == "LONG" else (signal.entry - exit_price) / risk
            return Trade(symbol, signal.direction, signal.score, future[0].opened_at.isoformat(), candle.opened_at.isoformat(), signal.entry, signal.stop, signal.target, outcome, result_r, offset)

    exit_candle = future[-1]
    result_r = (exit_candle.close - signal.entry) / risk if signal.direction == "LONG" else (signal.entry - exit_candle.close) / risk
    return Trade(symbol, signal.direction, signal.score, future[0].opened_at.isoformat(), exit_candle.opened_at.isoformat(), signal.entry, signal.stop, signal.target, "EXPIRED", result_r, len(future))


def run_strategy(candles: list[Candle], min_score: int, score_gap: int, reward_risk: float, max_holding: int) -> list[Trade]:
    points = build_analysis_points(candles)
    return run_strategy_points(candles, points, min_score, score_gap, reward_risk, max_holding)


def run_strategy_points(
    candles: list[Candle],
    points: list[AnalysisPoint],
    min_score: int,
    score_gap: int,
    reward_risk: float,
    max_holding: int,
) -> list[Trade]:
    trades = []
    point_position = 0
    while point_position < len(points):
        point = points[point_position]
        index = point.index
        if index >= len(candles) - max_holding:
            break
        signal = signal_from_point(point, min_score, score_gap, reward_risk)
        if signal is None:
            point_position += 1
            continue
        trade = simulate(candles[index].symbol, signal, candles[index + 1 : index + 1 + max_holding])
        trades.append(trade)
        next_index = index + max(trade.holding_hours, 1)
        while point_position < len(points) and points[point_position].index < next_index:
            point_position += 1
    return trades


def summarize(trades: list[Trade]) -> dict:
    closed = [trade for trade in trades if trade.outcome in {"TARGET_HIT", "STOP_HIT"}]
    wins = sum(1 for trade in closed if trade.outcome == "TARGET_HIT")
    losses = sum(1 for trade in closed if trade.outcome == "STOP_HIT")
    total_r = sum(trade.result_r for trade in trades)
    return {
        "setups": len(trades),
        "closed": len(closed),
        "wins": wins,
        "losses": losses,
        "expired": sum(1 for trade in trades if trade.outcome == "EXPIRED"),
        "win_rate": wins / (wins + losses) if wins + losses else 0.0,
        "average_r": mean([trade.result_r for trade in trades]) if trades else 0.0,
        "total_r": total_r,
    }


def search(
    candles: list[Candle],
    max_holding: int,
    minimum_train_trades: int,
    objective_name: str,
) -> tuple[dict, list[Trade], list[Trade]]:
    split = math.floor(len(candles) * 0.8)
    train = candles[:split]
    test = candles[split - 80 :]
    train_points = build_analysis_points(train)
    test_points = build_analysis_points(test)
    best = None
    best_train_trades = []
    for min_score in range(42, 73, 5):
        for score_gap in range(5, 26, 5):
            for reward_risk in (0.35, 0.5, 0.75, 1.0, 1.25, 1.5, 2.0):
                train_trades = run_strategy_points(train, train_points, min_score, score_gap, reward_risk, max_holding)
                summary = summarize(train_trades)
                if summary["closed"] < minimum_train_trades:
                    continue
                if objective_name == "win-rate":
                    objective = summary["win_rate"] * 100.0 + summary["total_r"] * 0.02 - summary["expired"] * 0.02
                else:
                    objective = summary["total_r"] + summary["win_rate"] * 10.0 - summary["expired"] * 0.05
                candidate = {
                    "min_score": min_score,
                    "score_gap": score_gap,
                    "reward_risk": reward_risk,
                    "objective": objective,
                    "train": summary,
                }
                if best is None or objective > best["objective"]:
                    best = candidate
                    best_train_trades = train_trades
    if best is None:
        best = {"min_score": 55, "score_gap": 15, "reward_risk": 1.5, "objective": 0.0, "train": summarize([])}
    test_trades = run_strategy_points(test, test_points, best["min_score"], best["score_gap"], best["reward_risk"], max_holding)
    return best, best_train_trades, test_trades


def latest_prediction(candles: list[Candle], config: dict) -> Signal | None:
    return build_signal(candles, config["min_score"], config["score_gap"], config["reward_risk"])


def write_trades(path: Path, trades: list[Trade]) -> None:
    with path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(Trade.__dataclass_fields__.keys()))
        writer.writeheader()
        for trade in trades:
            writer.writerow(trade.__dict__)


def main() -> None:
    parser = argparse.ArgumentParser(description="Research hourly BTC/ETH strategy thresholds without future leakage.")
    parser.add_argument("--input-directory", default="data/historical")
    parser.add_argument("--output-directory", default="data/research")
    parser.add_argument("--max-holding-hours", type=int, default=30)
    parser.add_argument("--minimum-train-trades", type=int, default=20)
    parser.add_argument("--objective", choices=["profit", "win-rate"], default="profit")
    args = parser.parse_args()

    input_directory = Path(args.input_directory)
    output_directory = Path(args.output_directory)
    output_directory.mkdir(parents=True, exist_ok=True)

    reports = []
    for path in sorted(input_directory.glob("*-3600.csv")):
        candles = load_candles(path)
        if len(candles) < 500:
            continue
        best, train_trades, test_trades = search(candles, args.max_holding_hours, args.minimum_train_trades, args.objective)
        prediction = latest_prediction(candles, best)
        report = {
            "symbol": candles[-1].symbol,
            "rows": len(candles),
            "from": candles[0].opened_at.isoformat(),
            "to": candles[-1].opened_at.isoformat(),
            "selected_strategy": {
                "min_score": best["min_score"],
                "score_gap": best["score_gap"],
                "reward_risk": best["reward_risk"],
                "objective": args.objective,
            },
            "train": best["train"],
            "test": summarize(test_trades),
            "latest_prediction": None
            if prediction is None
            else {
                "direction": prediction.direction,
                "score": prediction.score,
                "entry": round(prediction.entry, 2),
                "stop": round(prediction.stop, 2),
                "target": round(prediction.target, 2),
                "support": round(prediction.support, 2) if prediction.support else None,
                "resistance": round(prediction.resistance, 2) if prediction.resistance else None,
            },
        }
        reports.append(report)
        stem = path.stem.replace("-3600", "")
        write_trades(output_directory / f"{stem}-train-trades.csv", train_trades)
        write_trades(output_directory / f"{stem}-test-trades.csv", test_trades)

    report_path = output_directory / "hourly-strategy-report.json"
    report_path.write_text(json.dumps(reports, indent=2), encoding="utf-8")
    print(json.dumps(reports, indent=2))


if __name__ == "__main__":
    main()
