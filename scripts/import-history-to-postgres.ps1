param(
    [string] $InputDirectory = "data/historical",
    [string] $Container = "market-signal-dashboard-postgres",
    [string] $Database = "market_signal_dashboard",
    [string] $User = "market"
)

$ErrorActionPreference = "Stop"

Get-ChildItem -LiteralPath $InputDirectory -Filter "*.csv" | ForEach-Object {
    $containerPath = "/tmp/$($_.Name)"
    docker cp $_.FullName "${Container}:$containerPath"
    docker exec $Container psql -U $User -d $Database -c "create temporary table import_market_candles (symbol text, source text, interval_seconds integer, opened_at timestamptz, open numeric(24,10), high numeric(24,10), low numeric(24,10), close numeric(24,10), volume numeric(30,10)); copy import_market_candles from '$containerPath' with (format csv, header true); insert into market_candles(symbol, source, interval_seconds, opened_at, open, high, low, close, volume) select symbol, source, interval_seconds, opened_at, open, high, low, close, volume from import_market_candles on conflict (symbol, source, interval_seconds, opened_at) do nothing;"
    Write-Host "Imported $($_.FullName)"
}
