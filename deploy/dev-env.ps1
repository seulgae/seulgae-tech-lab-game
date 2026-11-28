param([switch]$Migration)
$ErrorActionPreference = 'Stop'
$credentialDirectory = Join-Path $env:USERPROFILE '.config\seulgae-tech-lab'
if ($Migration) {
    $env:DB_USERNAME = 'stlab_migrator'
    $passwordFile = Join-Path $credentialDirectory 'stlab_migrator.password'
} else {
    $env:DB_USERNAME = 'stlab_app'
    $passwordFile = Join-Path $credentialDirectory 'stlab_app.password'
}
$env:DB_URL = 'jdbc:postgresql://192.168.250.10:5432/stlab?currentSchema=lab'
$env:DB_PASSWORD = [IO.File]::ReadAllText($passwordFile).Trim()
$env:SERVER_ADDRESS = '127.0.0.1'
$env:LAB_RESEARCH_WRITE_ENABLED = 'true'
Write-Host "Loaded development environment for $env:DB_USERNAME. Password is not printed."
