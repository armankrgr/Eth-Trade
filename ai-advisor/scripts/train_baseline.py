import argparse
import joblib
import pandas as pd
from sklearn.ensemble import RandomForestClassifier
from sklearn.ensemble import GradientBoostingRegressor
from sklearn.metrics import classification_report
from sklearn.metrics import mean_absolute_error
from sklearn.model_selection import train_test_split


FEATURE_COLUMNS = [
    "rsi",
    "macd_line",
    "macd_signal",
    "macd_histogram",
    "ma20_distance",
    "ma50_distance",
    "long_score",
    "short_score",
    "support_distance",
    "resistance_distance",
    "volume",
]


def main() -> None:
    parser = argparse.ArgumentParser(description="Train baseline Eth-Trade direction model.")
    parser.add_argument("--features", required=True, help="CSV containing features and label_direction.")
    parser.add_argument("--output", default="ai-advisor-direction.joblib")
    args = parser.parse_args()

    target_columns = ["label_direction", "label_entry", "label_stop_loss", "label_take_profit"]
    data = pd.read_csv(args.features).dropna(subset=FEATURE_COLUMNS + target_columns)
    x = data[FEATURE_COLUMNS]
    y = data["label_direction"]

    x_train, x_test, y_train, y_test = train_test_split(
        x,
        y,
        test_size=0.2,
        shuffle=False,
    )

    model = RandomForestClassifier(
        n_estimators=300,
        max_depth=8,
        min_samples_leaf=20,
        class_weight="balanced",
        random_state=42,
    )
    model.fit(x_train, y_train)

    direction_predictions = model.predict(x_test)
    print("Direction model")
    print(classification_report(y_test, direction_predictions))

    regressors = {}
    for target in ["label_entry", "label_stop_loss", "label_take_profit"]:
        y_price = data[target]
        x_train_r, x_test_r, y_train_r, y_test_r = train_test_split(
            x,
            y_price,
            test_size=0.2,
            shuffle=False,
        )
        regressor = GradientBoostingRegressor(
            n_estimators=250,
            max_depth=3,
            learning_rate=0.04,
            random_state=42,
        )
        regressor.fit(x_train_r, y_train_r)
        predictions = regressor.predict(x_test_r)
        print(f"{target} MAE: {mean_absolute_error(y_test_r, predictions):.6f}")
        regressors[target] = regressor

    joblib.dump(
        {
            "direction_model": model,
            "regressors": regressors,
            "feature_columns": FEATURE_COLUMNS,
            "model_version": "rf-direction-gb-tradeplan-v1",
        },
        args.output,
    )


if __name__ == "__main__":
    main()
