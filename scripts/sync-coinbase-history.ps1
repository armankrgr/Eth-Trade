param(
    [string[]] $Products = @("ETH-USD", "BTC-USD"),
    [datetime] $From = [datetime]"2020-01-01T00:00:00Z",
    [datetime] $To = (Get-Date).ToUniversalTime(),
    [int] $GranularitySeconds = 86400,
    [string] $OutputDirectory = "data/historical"
)

$ErrorActionPreference = "Stop"
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null

foreach ($product in $Products) {
    $rows = New-Object System.Collections.Generic.List[string]
    $cursor = $From.ToUniversalTime()

    while ($cursor -lt $To.ToUniversalTime()) {
        $chunkEnd = $cursor.AddSeconds($GranularitySeconds * 299)
        if ($chunkEnd -gt $To.ToUniversalTime()) {
            $chunkEnd = $To.ToUniversalTime()
        }

        $startText = [uri]::EscapeDataString($cursor.ToString("o"))
        $endText = [uri]::EscapeDataString($chunkEnd.ToString("o"))
        $url = "https://api.exchange.coinbase.com/products/$product/candles?granularity=$GranularitySeconds&start=$startText&end=$endText"
        $response = Invoke-RestMethod -Uri $url -Headers @{ "User-Agent" = "market-signal-dashboard-history-sync" }

        foreach ($candle in $response) {
            # Coinbase returns: time, low, high, open, close, volume
            $openedAt = [DateTimeOffset]::FromUnixTimeSeconds([int64]$candle[0]).UtcDateTime.ToString("o")
            $rows.Add("$product,coinbase,$GranularitySeconds,$openedAt,$($candle[3]),$($candle[2]),$($candle[1]),$($candle[4]),$($candle[5])")
        }

        $cursor = $chunkEnd.AddSeconds($GranularitySeconds)
        Start-Sleep -Milliseconds 250
    }

    $path = Join-Path $OutputDirectory "$($product.ToLowerInvariant())-$GranularitySeconds.csv"
    @("symbol,source,interval_seconds,opened_at,open,high,low,close,volume") + ($rows | Sort-Object -Unique) |
        Set-Content -LiteralPath $path -Encoding UTF8
    Write-Host "Wrote $path"
}
