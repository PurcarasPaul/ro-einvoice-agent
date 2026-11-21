# Records live Claude runs of the eval so CI can replay them without a key.
# Run it yourself in a terminal where ANTHROPIC_API_KEY is set; this script never reads or prints the key.
# Estimated cost at list prices: Haiku 5.5 ~ $0.10, Opus 5.5 (effort low) ~ $3. Each run has a hard budget cap.
$ErrorActionPreference = "Stop"
if (-not $env:ANTHROPIC_API_KEY) { Write-Error "Set ANTHROPIC_API_KEY in this terminal first."; exit 2 }
Set-Location (Split-Path $PSScriptRoot -Parent)
.\mvnw.cmd -q package -DskipTests
java -jar target\ro-einvoice-agent.jar eval --mode record --model claude-haiku-5-5 --effort low --budget-usd 0.50
java -jar target\ro-einvoice-agent.jar eval --mode record --model claude-opus-5-5 --effort low --budget-usd 4.50
# A demo cassette for the README: one invoice end to end, replayable with `extract --replay`.
java -jar target\ro-einvoice-agent.jar extract samples\invoice-scan.txt --fixtures eval\golden\companies.json --record --cassettes eval\cassettes\demo --quiet
Write-Host "Done. Reports are in eval\reports\, recordings in eval\cassettes\."
