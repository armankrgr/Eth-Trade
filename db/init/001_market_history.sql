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
