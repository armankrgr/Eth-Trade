param(
    [string] $Container = "market-signal-dashboard-postgres",
    [string] $Database = "market_signal_dashboard",
    [string] $User = "market",
    [string] $SchemaFile = "db/init/001_market_history.sql"
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path -LiteralPath $SchemaFile)) {
    throw "Schema file not found: $SchemaFile"
}

$containerPath = "/tmp/001_market_history.sql"
docker cp $SchemaFile "${Container}:$containerPath"
docker exec $Container psql -U $User -d $Database -v ON_ERROR_STOP=1 -f $containerPath

Write-Host "Applied schema from $SchemaFile to $Database in $Container"
