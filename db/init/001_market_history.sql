create table if not exists market_candles (
    id bigserial primary key,
    symbol text not null,
    source text not null,
    interval_seconds integer not null,
    opened_at timestamptz not null,
    open numeric(24, 10) not null,
    high numeric(24, 10) not null,
    low numeric(24, 10) not null,
    close numeric(24, 10) not null,
    volume numeric(30, 10) not null,
    created_at timestamptz not null default now(),
    unique (symbol, source, interval_seconds, opened_at)
);

create index if not exists idx_market_candles_symbol_time
    on market_candles (symbol, interval_seconds, opened_at);

create index if not exists idx_market_candles_symbol_source_interval_time_desc
    on market_candles (symbol, source, interval_seconds, opened_at desc);

create table if not exists backtest_runs (
    id bigserial primary key,
    symbol text not null,
    source text not null,
    interval_seconds integer not null,
    from_time timestamptz not null,
    to_time timestamptz not null,
    model_version text not null,
    total_setups integer not null,
    wins integer not null,
    losses integer not null,
    expired integer not null,
    win_rate numeric(12, 8) not null,
    average_r numeric(12, 8) not null,
    created_at timestamptz not null default now()
);

create table if not exists backtest_trades (
    id bigserial primary key,
    run_id bigint not null references backtest_runs(id) on delete cascade,
    symbol text not null,
    direction text not null,
    risk_level text not null,
    score integer not null,
    entry_time timestamptz not null,
    entry_price numeric(24, 10) not null,
    stop_loss numeric(24, 10) not null,
    target numeric(24, 10),
    outcome text not null,
    exit_time timestamptz not null,
    exit_price numeric(24, 10) not null,
    result_r numeric(12, 8) not null,
    holding_candles integer not null
);

create index if not exists idx_backtest_trades_run_outcome
    on backtest_trades (run_id, outcome);

create table if not exists strategy_experiments (
    id bigserial primary key,
    name text not null,
    symbol text not null,
    source text not null,
    interval_seconds integer not null,
    from_time timestamptz not null,
    to_time timestamptz not null,
    strategy_version text not null,
    minimum_score integer not null,
    target_win_rate numeric(12, 8) not null default 0.75,
    target_test_score numeric(12, 8) not null default 0.90,
    parameters jsonb not null default '{}'::jsonb,
    notes text,
    created_at timestamptz not null default now(),
    unique (name, strategy_version, symbol, source, interval_seconds, from_time, to_time)
);

create index if not exists idx_strategy_experiments_symbol_time
    on strategy_experiments (symbol, interval_seconds, from_time, to_time);

create table if not exists model_training_runs (
    id bigserial primary key,
    experiment_id bigint references strategy_experiments(id) on delete set null,
    model_name text not null,
    model_version text not null,
    symbol text not null,
    source text not null,
    interval_seconds integer not null,
    training_from timestamptz not null,
    training_to timestamptz not null,
    validation_from timestamptz,
    validation_to timestamptz,
    test_from timestamptz,
    test_to timestamptz,
    training_rows bigint not null default 0,
    validation_rows bigint not null default 0,
    test_rows bigint not null default 0,
    accuracy numeric(12, 8),
    precision_score numeric(12, 8),
    recall_score numeric(12, 8),
    win_rate numeric(12, 8),
    profit_factor numeric(12, 8),
    max_drawdown numeric(12, 8),
    metrics jsonb not null default '{}'::jsonb,
    artifact_path text,
    created_at timestamptz not null default now(),
    unique (model_name, model_version, symbol, source, interval_seconds)
);

create index if not exists idx_model_training_runs_symbol_created
    on model_training_runs (symbol, created_at desc);

create table if not exists model_predictions (
    id bigserial primary key,
    training_run_id bigint references model_training_runs(id) on delete set null,
    symbol text not null,
    source text not null,
    interval_seconds integer not null,
    predicted_at timestamptz not null,
    candle_opened_at timestamptz,
    direction text not null,
    confidence numeric(12, 8) not null,
    score integer not null,
    entry_price numeric(24, 10),
    stop_loss numeric(24, 10),
    take_profit numeric(24, 10),
    support_price numeric(24, 10),
    resistance_price numeric(24, 10),
    feature_vector jsonb not null default '{}'::jsonb,
    actual_outcome text,
    actual_result_r numeric(12, 8),
    created_at timestamptz not null default now()
);

create index if not exists idx_model_predictions_symbol_time
    on model_predictions (symbol, interval_seconds, predicted_at desc);

create index if not exists idx_model_predictions_training_run
    on model_predictions (training_run_id, predicted_at desc);

create table if not exists live_trade_positions (
    id bigserial primary key,
    symbol text not null,
    direction text not null,
    quantity numeric(30, 10) not null default 1,
    entry_price numeric(24, 10) not null,
    entered_at timestamptz not null,
    stop_loss numeric(24, 10),
    take_profit numeric(24, 10),
    support_price numeric(24, 10),
    resistance_price numeric(24, 10),
    status text not null default 'OPEN',
    closed_at timestamptz,
    exit_price numeric(24, 10),
    realized_profit_loss numeric(30, 10),
    notes text,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create index if not exists idx_live_trade_positions_symbol_status
    on live_trade_positions (symbol, status, entered_at desc);
